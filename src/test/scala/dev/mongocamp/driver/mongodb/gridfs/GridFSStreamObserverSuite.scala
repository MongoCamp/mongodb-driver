package dev.mongocamp.driver.mongodb.gridfs

import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import scala.concurrent.duration._
import scala.concurrent.Await

class GridFSStreamObserverSuite extends munit.FunSuite {

  // runs the callbacks of `done` on the completing thread
  implicit private val parasitic: scala.concurrent.ExecutionContext = scala.concurrent.ExecutionContext.parasitic

  // these tests check the state right after onNext, so the write runs on the calling thread (the default executor writes on the I/O pool, see GridFSStreamObserverIoSuite)
  private val direct: java.util.concurrent.Executor = (command: Runnable) => command.run()

  private def directObserver(out: OutputStream): GridFSStreamObserver = {
    val observer = GridFSStreamObserver(out)
    observer.executor = direct
    observer
  }

  // the demand is one chunk per request, so a chunk is only accepted after onSubscribe
  private def subscribedDirect(out: OutputStream): GridFSStreamObserver = {
    val observer = directObserver(out)
    observer.onSubscribe(new org.mongodb.scala.Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = ()
      override def isUnsubscribed: Boolean = false
    })
    observer
  }

  private class BlockingOutputStream extends OutputStream {
    val inWrite          = new CountDownLatch(1)
    val release          = new CountDownLatch(1)
    val writing          = new AtomicBoolean(false)
    val overlap          = new AtomicBoolean(false)
    val writes           = new AtomicInteger(0)
    val closes           = new AtomicInteger(0)
    val writeAfterCancel = new AtomicBoolean(false)

    override def write(b: Int): Unit = {
      writing.set(true)
      writes.incrementAndGet()
      inWrite.countDown()
      release.await(5, TimeUnit.SECONDS)
      writing.set(false)
    }

    override def close(): Unit = {
      if (writing.get()) overlap.set(true)
      closes.incrementAndGet()
    }
  }

  test("a failing write unsubscribes the subscription exactly once and done fails with the write error") {
    val unsubscribes = new AtomicInteger(0)
    val closes       = new AtomicInteger(0)
    val out          = new OutputStream {
      override def write(b: Int): Unit = throw new java.io.IOException("disk full")
      override def close(): Unit       = closes.incrementAndGet()
    }
    val subscription = new org.mongodb.scala.Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = unsubscribes.incrementAndGet()
      override def isUnsubscribed: Boolean = unsubscribes.get() > 0
    }
    val observer = directObserver(out)
    observer.onSubscribe(subscription)
    observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    observer.onNext(ByteBuffer.wrap(Array[Byte](2)))
    assertEquals(unsubscribes.get(), 1)
    assertEquals(closes.get(), 1)
    val e = intercept[java.io.IOException](Await.result(observer.done, 1.second))
    assertEquals(e.getMessage, "disk full")
    observer.cancel()
    assertEquals(unsubscribes.get(), 1)
  }

  test("an unsubscribe failure never escapes onNext or cancel and the stream is closed before done fails") {
    val closes          = new AtomicInteger(0)
    val closedWhenFails = new AtomicBoolean(false)
    val out             = new OutputStream {
      override def write(b: Int): Unit = throw new java.io.IOException("disk full")
      override def close(): Unit       = closes.incrementAndGet()
    }
    val subscription = new org.mongodb.scala.Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = throw new IllegalStateException("unsubscribe failed")
      override def isUnsubscribed: Boolean = false
    }
    val observer = directObserver(out)
    observer.done.failed.foreach(
      _ => closedWhenFails.set(closes.get() == 1)
    )
    observer.onSubscribe(subscription)
    observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    observer.cancel()
    assert(closedWhenFails.get(), "done failed before the stream was closed")
    assertEquals(closes.get(), 1)
    val failure = intercept[java.io.IOException](Await.result(observer.done, 1.second))
    assertEquals(failure.getMessage, "disk full")
  }

  test("a download cancelled before the subscription arrives does not throw when the unsubscribe fails") {
    val subscription = new org.mongodb.scala.Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = throw new IllegalStateException("unsubscribe failed")
      override def isUnsubscribed: Boolean = false
    }
    val observer = GridFSStreamObserver(new java.io.ByteArrayOutputStream())
    observer.cancel()
    observer.onSubscribe(subscription)
    intercept[CancellationException](Await.result(observer.done, 1.second))
  }

  test("cancel does not throw when the unsubscribe fails") {
    val subscription = new org.mongodb.scala.Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = throw new IllegalStateException("unsubscribe failed")
      override def isUnsubscribed: Boolean = false
    }
    val observer = GridFSStreamObserver(new java.io.ByteArrayOutputStream())
    observer.onSubscribe(subscription)
    observer.cancel()
    intercept[CancellationException](Await.result(observer.done, 1.second))
  }

  test("cancel during a write neither blocks nor closes the stream while the write runs, and closes it once") {
    val out      = new BlockingOutputStream
    val observer = subscribedDirect(out)
    val writer   = new Thread(
      () => observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    )
    writer.start()
    val inWriteReached = out.inWrite.await(5, TimeUnit.SECONDS)
    assert(inWriteReached)
    observer.cancel()
    assert(!out.overlap.get(), "stream closed while a write was in flight")
    out.release.countDown()
    writer.join(5000)
    assert(!out.overlap.get(), "stream closed while a write was in flight")
    assertEquals(out.closes.get(), 1)
    assertEquals(out.writes.get(), 1)
    intercept[CancellationException](Await.result(observer.done, 1.second))
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("a write that fails after cancel does not run the error path") {
    val closes  = new AtomicInteger(0)
    val inWrite = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val out     = new OutputStream {
      def write(b: Int): Unit = {
        inWrite.countDown()
        release.await(5, TimeUnit.SECONDS)
        throw new java.io.IOException("late failure")
      }
      override def close(): Unit = closes.incrementAndGet()
    }
    val observer = subscribedDirect(out)
    val writer   = new Thread(
      () => observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    )
    writer.start()
    val inWriteReached = inWrite.await(5, TimeUnit.SECONDS)
    assert(inWriteReached)
    observer.cancel()
    release.countDown()
    writer.join(5000)
    assertEquals(closes.get(), 1)
    intercept[CancellationException](Await.result(observer.done, 1.second))
  }

  test("onNext after cancel writes nothing") {
    val out      = new BlockingOutputStream
    val observer = directObserver(out)
    observer.cancel()
    observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    assertEquals(out.writes.get(), 0)
    assertEquals(out.closes.get(), 1)
  }

  test("cancel from inside the write of the caller defers the close until the write returned") {
    val closeDuringWrite               = new AtomicBoolean(false)
    val writing                        = new AtomicBoolean(false)
    val closes                         = new AtomicInteger(0)
    var observer: GridFSStreamObserver = null
    val out                            = new OutputStream {
      def write(b: Int): Unit = {
        writing.set(true)
        observer.cancel()
        writing.set(false)
      }
      override def close(): Unit = {
        if (writing.get()) closeDuringWrite.set(true)
        closes.incrementAndGet()
      }
    }
    observer = subscribedDirect(out)
    observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    assert(!closeDuringWrite.get(), "stream closed during the write that called cancel")
    assertEquals(closes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("cancel right after the write returned closes the stream exactly once") {
    val closes = new AtomicInteger(0)
    val out    = new OutputStream {
      def write(b: Int): Unit    = ()
      override def close(): Unit = closes.incrementAndGet()
    }
    val observer = new GridFSStreamObserver(out) {
      override private[gridfs] def afterWrite(): Unit = cancel()
    }
    observer.executor = direct
    observer.onSubscribe(new org.mongodb.scala.Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = ()
      override def isUnsubscribed: Boolean = false
    })
    observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    assertEquals(closes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("completed and resultLength are set when done completes") {
    val observer       = GridFSStreamObserver(new java.io.ByteArrayOutputStream())
    @volatile var seen = (false, 0L)
    val seenLatch      = new java.util.concurrent.CountDownLatch(1)
    // shadows the class-level parasitic context: this callback runs on the global context
    implicit val parasitic: scala.concurrent.ExecutionContext = scala.concurrent.ExecutionContext.global
    observer.done.failed.foreach {
      _ =>
        seen = (observer.completed.get(), observer.resultLength.get())
        seenLatch.countDown()
    }
    observer.cancel()
    // done is completed on the I/O pool after the close
    assert(seenLatch.await(5, java.util.concurrent.TimeUnit.SECONDS), "done did not fail")
    assertEquals(seen, (true, -1L))
  }

  test("done fails only after the stream is closed (cancel and error without a running write)") {
    List[GridFSStreamObserver => Unit](_.cancel(), _.onError(new IllegalStateException("boom"))).foreach {
      stop =>
        val closed = new AtomicBoolean(false)
        val stream = new OutputStream {
          override def write(b: Int): Unit = ()
          override def close(): Unit       = closed.set(true)
        }
        val observer = GridFSStreamObserver(stream)
        val seenOpen = new AtomicBoolean(true)
        val seen     = new java.util.concurrent.CountDownLatch(1)
        observer.done.failed.foreach {
          _ => seenOpen.set(!closed.get()); seen.countDown()
        }
        stop(observer)
        // the close and the completion of done run on the I/O pool
        assert(seen.await(5, java.util.concurrent.TimeUnit.SECONDS), "done did not fail")
        assert(closed.get())
        assert(!seenOpen.get(), "a waiter on done must not see an open stream")
    }
  }

  test("cancel racing a write: the stream is closed exactly once and resultLength is -1") {
    val iterations                               = 3000
    val barrier                                  = new CyclicBarrier(2)
    @volatile var observer: GridFSStreamObserver = null
    val failures                                 = new AtomicInteger(0)
    val errors                                   = new java.util.concurrent.ConcurrentLinkedQueue[Throwable]()
    def guarded(body: => Unit): Thread           = new Thread(
      () => {
        try body
        catch { case t: Throwable => errors.add(t); barrier.reset() }
      }
    )
    val writer = guarded {
      (1 to iterations).foreach {
        _ =>
          val counter = new AtomicInteger(0)
          observer = subscribedDirect(new OutputStream {
            def write(b: Int): Unit    = ()
            override def close(): Unit = counter.incrementAndGet()
          })
          barrier.await(10, java.util.concurrent.TimeUnit.SECONDS)
          observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
          barrier.await(10, java.util.concurrent.TimeUnit.SECONDS)
          if (counter.get() != 1 || observer.resultLength.get() != -1L) failures.incrementAndGet()
      }
    }
    val canceller = guarded {
      (1 to iterations).foreach {
        _ => barrier.await(10, java.util.concurrent.TimeUnit.SECONDS); observer.cancel(); barrier.await(10, java.util.concurrent.TimeUnit.SECONDS)
      }
    }
    writer.start()
    canceller.start()
    writer.join(60000)
    canceller.join(60000)
    assert(!writer.isAlive && !canceller.isAlive, "worker thread did not finish in time")
    assert(errors.isEmpty, s"worker thread failed: $errors")
    assertEquals(failures.get(), 0, "every iteration closes the stream exactly once")
  }
}
