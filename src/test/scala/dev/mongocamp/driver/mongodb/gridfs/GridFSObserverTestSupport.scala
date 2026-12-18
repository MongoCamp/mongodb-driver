package dev.mongocamp.driver.mongodb.gridfs

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.mongodb.scala.Subscription
import scala.concurrent.duration._
import scala.concurrent.Await
import scala.jdk.CollectionConverters._
import scala.util.Failure
import scala.util.Success

/** Helpers of the GridFSStreamObserver suites. Nothing here assumes the thread on which the observer writes: the tests wait for `done` or a latch. */
trait GridFSObserverTestSupport { self: munit.FunSuite =>

  protected val timeoutSeconds = 5L

  /** How long a blocked write waits for `release`: clearly longer than any wait of a test, so a test never sees a write end by its own timeout. */
  protected val blockedWriteSeconds = 4 * timeoutSeconds

  /** Records every write. The `blockAt`-th write (1-based) waits for `release`, the `failAt`-th write throws `failure`. */
  protected class TestOutput(blockAt: Int = 0, failAt: Int = 0) extends OutputStream {
    val failure                         = new IOException("disk full")
    val buffer                          = new ByteArrayOutputStream()
    val writeThreads                    = new LinkedBlockingQueue[String]()
    val writes                          = new AtomicInteger(0)
    val finishedWrites                  = new AtomicInteger(0)
    val closes                          = new AtomicInteger(0)
    val inWrite                         = new CountDownLatch(1)
    val release                         = new CountDownLatch(1)
    val closed                          = new CountDownLatch(1)
    val written                         = new CountDownLatch(1)
    val interrupted                     = new AtomicBoolean(false)
    @volatile var closedWhileWriting    = false
    @volatile var sizeAtClose           = -1
    private val writing                 = new AtomicBoolean(false)

    override def write(b: Int): Unit = write(Array(b.toByte), 0, 1)

    override def write(b: Array[Byte], off: Int, len: Int): Unit = {
      val n = writes.incrementAndGet()
      writeThreads.add(Thread.currentThread().getName)
      writing.set(true)
      try {
        if (n == blockAt) {
          inWrite.countDown()
          try release.await(blockedWriteSeconds, TimeUnit.SECONDS)
          catch { case _: InterruptedException => interrupted.set(true) }
        }
        if (n == failAt) throw failure
        buffer.write(b, off, len)
        finishedWrites.incrementAndGet()
        written.countDown()
      }
      finally writing.set(false)
    }

    override def close(): Unit = {
      if (writing.get()) closedWhileWriting = true
      sizeAtClose = buffer.size()
      closes.incrementAndGet()
      closed.countDown()
    }
  }

  /** A subscription that records the demand: `requests` holds (n, snapshot()) for the test to consume, `allRequests` keeps n of every request.
    * The `blockRequestAt`-th request (1-based) waits for `releaseRequest`. `duringRequest` (stub, number of the request) runs inside every request. `overlapped` is set when `request` and `unsubscribe` run at the same time (Reactive Streams 2.7).
    */
  protected class StubSubscription(snapshot: () => Int = () => 0, blockRequestAt: Int = 0, duringRequest: (StubSubscription, Int) => Unit = (_, _) => ()) extends Subscription {
    val requests                     = new LinkedBlockingQueue[(Long, Int)]()
    private val log                  = new ConcurrentLinkedQueue[Long]()
    val unsubscribed                 = new CountDownLatch(1)
    val unsubscribes                 = new AtomicInteger(0)
    val inRequest                    = new CountDownLatch(1)
    val releaseRequest               = new CountDownLatch(1)
    @volatile var overlapped         = false
    private val active               = new AtomicInteger(0)

    private def serial[T](body: => T): T = {
      if (active.incrementAndGet() > 1) overlapped = true
      try body
      finally active.decrementAndGet()
    }

    def allRequests: List[Long] = log.asScala.toList

    override def request(n: Long): Unit = serial {
      log.add(n)
      requests.add((n, snapshot()))
      if (log.size() == blockRequestAt) {
        inRequest.countDown()
        releaseRequest.await(blockedWriteSeconds, TimeUnit.SECONDS)
      }
      // runs inside the request, e.g. to call the observer reentrantly or to fail the request
      duringRequest(this, log.size())
    }

    override def unsubscribe(): Unit = serial {
      unsubscribes.incrementAndGet()
      unsubscribed.countDown()
    }

    override def isUnsubscribed: Boolean = unsubscribes.get() > 0
  }

  protected def chunk(index: Int, size: Int = 4): Array[Byte] = Array.fill[Byte](size)(index.toByte)

  /** Delivers the chunks like a publisher that respects the demand: a chunk is only delivered while there is demand, otherwise the next request is awaited. */
  protected def publish(observer: GridFSStreamObserver, subscription: StubSubscription, chunks: Seq[Array[Byte]]): Unit = {
    var credit = 0L
    chunks.foreach {
      bytes =>
        while (credit == 0L) {
          val request = subscription.requests.poll(timeoutSeconds, TimeUnit.SECONDS)
          assert(request != null, "no demand for the next chunk")
          credit = if (Long.MaxValue - credit < request._1) Long.MaxValue else credit + request._1
        }
        if (credit != Long.MaxValue) credit -= 1
        observer.onNext(ByteBuffer.wrap(bytes))
    }
  }

  protected def runInThread(body: => Unit): CountDownLatch = {
    val finished = new CountDownLatch(1)
    val thread   = new Thread(() => try body finally finished.countDown())
    thread.setDaemon(true)
    thread.start()
    finished
  }

  protected def awaitLatch(latch: CountDownLatch, clue: String): Unit =
    // the wait must not run inside `assert`: munit synchronizes its assert on the suite, so a thread that asserts meanwhile (e.g. `publish`) would block until the wait ends
    awaited(latch.await(timeoutSeconds, TimeUnit.SECONDS), clue)

  /** Asserts an already computed result: blocking calls are evaluated by the caller, never inside `assert` (see awaitLatch). */
  protected def awaited(result: Boolean, clue: String): Unit =
    assert(result, clue)

  protected def doneLength(observer: GridFSStreamObserver): Long = Await.result(observer.done, timeoutSeconds.seconds)

  /** The failure `done` ends with, fails the test when `done` succeeds or does not complete. */
  protected def doneFailure(observer: GridFSStreamObserver): Throwable = {
    Await.ready(observer.done, timeoutSeconds.seconds)
    observer.done.value.get match {
      case Failure(t) => t
      case Success(v) => fail("done succeeded with " + v)
    }
  }
}
