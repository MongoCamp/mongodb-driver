package dev.mongocamp.driver.mongodb.gridfs

import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import scala.concurrent.duration._

/** Guarantees of the download observer that hold for a synchronous and for an asynchronous write. The tests wait for `done` or a latch and never assume the
  * thread on which the observer writes.
  */
class GridFSStreamObserverGuaranteeSuite extends munit.FunSuite with GridFSObserverTestSupport {

  private def subscribed(out: OutputStream, sub: StubSubscription = new StubSubscription()): (GridFSStreamObserver, StubSubscription) = {
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(sub)
    (observer, sub)
  }

  test("the first failing write stops the download: done fails with the same exception, nothing is written afterwards") {
    val out             = new TestOutput(failAt = 1)
    val (observer, sub) = subscribed(out)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    assert(doneFailure(observer) eq out.failure)
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    observer.onNext(ByteBuffer.wrap(chunk(2)))
    observer.onComplete()
    assertEquals(out.writes.get(), 1)
    assertEquals(out.closes.get(), 1)
    assertEquals(sub.unsubscribes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
    assert(observer.completed.get())
  }

  test("cancel before the first chunk: no write, the stream is closed once, done fails with a CancellationException") {
    val out             = new TestOutput()
    val (observer, sub) = subscribed(out)
    observer.cancel()
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    observer.cancel()
    assertEquals(out.writes.get(), 0)
    assertEquals(out.closes.get(), 1)
    assertEquals(sub.unsubscribes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("cancel during a running write does not interrupt it, no write starts afterwards and the stream is closed right after it") {
    val out           = new TestOutput(blockAt = 1)
    val (observer, _) = subscribed(out)
    try {
      runInThread(observer.onNext(ByteBuffer.wrap(chunk(1))))
      awaitLatch(out.inWrite, "the write did not start")
      observer.cancel()
      assert(!out.closedWhileWriting, "the stream was closed while the write was running")
      assertEquals(out.closes.get(), 0)
      // admitted after cancel() returned: must not be written
      observer.onNext(ByteBuffer.wrap(chunk(2)))
    }
    finally out.release.countDown()
    awaitLatch(out.closed, "the stream was not closed after the write")
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    assert(!out.interrupted.get(), "the running write was interrupted")
    assert(!out.closedWhileWriting, "the stream was closed while the write was running")
    assertEquals(out.writes.get(), 1)
    assertEquals(out.closes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("cancel from inside the write: the stream is closed once, after the write") {
    val closes                                   = new AtomicInteger(0)
    val closeDuringWrite                         = new AtomicBoolean(false)
    val writing                                  = new AtomicBoolean(false)
    val closed                                   = new CountDownLatch(1)
    @volatile var observer: GridFSStreamObserver = null
    val out                                      = new OutputStream {
      def write(b: Int): Unit = {
        writing.set(true)
        observer.cancel()
        writing.set(false)
      }
      override def close(): Unit = {
        if (writing.get()) closeDuringWrite.set(true)
        closes.incrementAndGet()
        closed.countDown()
      }
    }
    observer = GridFSStreamObserver(out)
    observer.onSubscribe(new StubSubscription())
    observer.onNext(ByteBuffer.wrap(chunk(1, 1)))
    awaitLatch(closed, "the stream was not closed")
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    assert(!closeDuringWrite.get(), "the stream was closed during the write that called cancel")
    assertEquals(closes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("onError closes the stream once and done fails with that error") {
    val out             = new TestOutput()
    val (observer, sub) = subscribed(out)
    val error           = new IllegalStateException("boom")
    observer.onError(error)
    observer.onError(new IllegalStateException("second"))
    assert(doneFailure(observer) eq error)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    observer.onComplete()
    assertEquals(out.writes.get(), 0)
    assertEquals(out.closes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
    assert(observer.completed.get())
  }

  test("onComplete closes the stream once and done succeeds with the number of bytes") {
    val out             = new TestOutput()
    val (observer, sub) = subscribed(out)
    publish(observer, sub, Seq(chunk(1, 3), chunk(2, 5), chunk(3, 7)))
    observer.onComplete()
    assertEquals(doneLength(observer), 15L)
    observer.onComplete()
    assertEquals(out.closes.get(), 1)
    assertEquals(out.sizeAtClose, 15)
    assertEquals(out.buffer.size(), 15)
    assertEquals(observer.resultLength.get(), 15L)
    assert(observer.completed.get())
  }

  test("onNext after onComplete or onError is ignored") {
    List[GridFSStreamObserver => Unit](_.onComplete(), _.onError(new IllegalStateException("boom"))).foreach {
      stop =>
        val out             = new TestOutput()
        val (observer, sub) = subscribed(out)
        publish(observer, sub, Seq(chunk(1)))
        stop(observer)
        scala.concurrent.Await.ready(observer.done, timeoutSeconds.seconds)
        val length = observer.resultLength.get()
        val writes = out.writes.get()
        observer.onNext(ByteBuffer.wrap(chunk(2)))
        assertEquals(out.writes.get(), writes)
        assertEquals(out.closes.get(), 1)
        assertEquals(observer.resultLength.get(), length)
    }
  }

  test("onNext after cancel never writes, also not when called repeatedly") {
    val out           = new TestOutput()
    val (observer, _) = subscribed(out)
    observer.cancel()
    (1 to 3).foreach(
      i => observer.onNext(ByteBuffer.wrap(chunk(i)))
    )
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    assertEquals(out.writes.get(), 0)
    assertEquals(out.closes.get(), 1)
  }
}
