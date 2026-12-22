package dev.mongocamp.driver.mongodb.gridfs

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import scala.concurrent.duration._
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global

/** A fatal error that is not a VirtualMachineError, so no code path treats it specially. */
class GridFSFatalTestError extends LinkageError("fatal write error")

/** The download observer writes on the I/O pool with one chunk in flight (default executor, nothing is replaced here). Blocking calls run in their own thread
  * and latches are released in `finally`, so a failing test does not hang.
  */
class GridFSStreamObserverIoSuite extends munit.FunSuite with GridFSObserverTestSupport {

  private def subscribed(out: TestOutput): (GridFSStreamObserver, StubSubscription) = {
    val sub = new StubSubscription(
      () => out.finishedWrites.get()
    )
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(sub)
    (observer, sub)
  }

  // how often the stream was closed at the moment `done` completed: it must be 1, a waiter never sees an open stream
  private def closesAtDone(out: TestOutput, observer: GridFSStreamObserver): (CountDownLatch, AtomicInteger) = {
    val latch  = new CountDownLatch(1)
    val closes = new AtomicInteger(-1)
    observer.done.onComplete {
      _ =>
        closes.set(out.closes.get())
        latch.countDown()
    }
    (latch, closes)
  }

  test("the write runs on an I/O pool thread, not on the thread that called onNext") {
    val out           = new TestOutput()
    val (observer, _) = subscribed(out)
    val callerName    = Thread.currentThread().getName
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    observer.onComplete()
    assertEquals(doneLength(observer), 4L)
    val writeThread = out.writeThreads.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(writeThread.startsWith("mongocamp-gridfs-io-"), "the write ran on " + writeThread)
    assertNotEquals(writeThread, callerName)
  }

  test("onNext returns while the write is blocked") {
    val out           = new TestOutput(blockAt = 1)
    val (observer, _) = subscribed(out)
    try {
      val returned = runInThread(observer.onNext(ByteBuffer.wrap(chunk(1))))
      awaitLatch(out.inWrite, "the write did not start")
      awaitLatch(returned, "onNext is blocked by the write")
    }
    finally out.release.countDown()
    observer.onComplete()
    assertEquals(doneLength(observer), 4L)
    assertEquals(out.closes.get(), 1)
  }

  test("demand: 1 requested in onSubscribe, the next request only after the write finished, never more than one chunk pending") {
    val out             = new TestOutput(blockAt = 1)
    val (observer, sub) = subscribed(out)
    assertEquals(sub.allRequests, List(1L))
    try {
      runInThread(observer.onNext(ByteBuffer.wrap(chunk(1))))
      awaitLatch(out.inWrite, "the write did not start")
      // the write is blocked: no further demand
      assertEquals(sub.allRequests, List(1L))
    }
    finally out.release.countDown()
    // the initial request, then one request per finished write
    assertEquals(sub.requests.poll(timeoutSeconds, TimeUnit.SECONDS), (1L, 0))
    val second = sub.requests.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(second != null, "no request after the write")
    assertEquals(second._1, 1L)
    assert(second._2 >= 1, "requested before the write finished")
    observer.onNext(ByteBuffer.wrap(chunk(2)))
    val third = sub.requests.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(third != null, "no request after the second write")
    assertEquals(third._1, 1L)
    assert(third._2 >= 2, "requested before the second write finished")
    observer.onComplete()
    assertEquals(doneLength(observer), 8L)
    assertEquals(sub.allRequests, List(1L, 1L, 1L))
  }

  test("50 chunks are written in order and done is the total") {
    val out             = new TestOutput()
    val (observer, sub) = subscribed(out)
    val chunks          = (1 to 50).map(
      i => chunk(i)
    )
    publish(observer, sub, chunks)
    observer.onComplete()
    assertEquals(doneLength(observer), 200L)
    assertEquals(out.buffer.toByteArray.toList, chunks.flatten.toList)
    assertEquals(out.closes.get(), 1)
  }

  test("onNext(last) directly followed by onComplete while the write is blocked: the complete data is written and the stream is closed once") {
    val out             = new TestOutput(blockAt = 2)
    val (observer, sub) = subscribed(out)
    try {
      val returned = runInThread {
        publish(observer, sub, Seq(chunk(1), chunk(2)))
        observer.onComplete()
      }
      awaitLatch(out.inWrite, "the last write did not start")
      // onComplete returned while the write is still blocked: the completion is pending (completePending)
      awaitLatch(returned, "onNext and onComplete are blocked by the write")
      // the completion must not close the stream under the running write
      assertEquals(out.closes.get(), 0)
    }
    finally out.release.countDown()
    assertEquals(doneLength(observer), 8L)
    assertEquals(out.buffer.toByteArray.toList, (chunk(1) ++ chunk(2)).toList)
    assertEquals(out.sizeAtClose, 8)
    assert(!out.closedWhileWriting)
    assertEquals(out.closes.get(), 1)
  }

  test("onComplete without a write in flight closes the stream once and done succeeds") {
    val out             = new TestOutput()
    val (observer, sub) = subscribed(out)
    publish(observer, sub, Seq(chunk(1)))
    awaitLatch(out.written, "the write did not finish")
    observer.onComplete()
    assertEquals(doneLength(observer), 4L)
    assertEquals(out.closes.get(), 1)

    val empty              = new TestOutput()
    val (emptyObserver, _) = subscribed(empty)
    emptyObserver.onComplete()
    assertEquals(doneLength(emptyObserver), 0L)
    assertEquals(empty.closes.get(), 1)
  }

  test("cancel while the write is blocked: the stream is closed after the write and done fails with a CancellationException") {
    val out           = new TestOutput(blockAt = 1)
    val (observer, _) = subscribed(out)
    try {
      runInThread(observer.onNext(ByteBuffer.wrap(chunk(1))))
      awaitLatch(out.inWrite, "the write did not start")
      observer.cancel()
      assertEquals(out.closes.get(), 0)
    }
    finally out.release.countDown()
    awaitLatch(out.closed, "the stream was not closed after the write")
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    assert(!out.closedWhileWriting, "the stream was closed while the write was running")
    assertEquals(out.closes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("a failing write on chunk 3: chunk 4 is never requested and the error is the write error") {
    val out             = new TestOutput(failAt = 3)
    val (observer, sub) = subscribed(out)
    publish(
      observer,
      sub,
      (1 to 3).map(
        i => chunk(i)
      )
    )
    assert(doneFailure(observer) eq out.failure)
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    // the initial request and one per successful write, none after the failure
    assertEquals(sub.allRequests, List(1L, 1L, 1L))
    assertEquals(out.writes.get(), 3)
    assertEquals(out.closes.get(), 1)
    assertEquals(observer.resultLength.get(), -1L)
  }

  test("onError while the write is blocked: done fails only after the write ended and the stream is closed") {
    val out              = new TestOutput(blockAt = 1)
    val (observer, _)    = subscribed(out)
    val boom             = new IllegalStateException("boom")
    val (atDone, closes) = closesAtDone(out, observer)
    try {
      runInThread(observer.onNext(ByteBuffer.wrap(chunk(1))))
      awaitLatch(out.inWrite, "the write did not start")
      observer.onError(boom)
      assert(!observer.done.isCompleted, "done completed while the write is blocked")
      assertEquals(out.closes.get(), 0)
    }
    finally out.release.countDown()
    assert(doneFailure(observer) eq boom)
    awaitLatch(atDone, "done did not complete")
    assertEquals(closes.get(), 1)
    assertEquals(out.closes.get(), 1)
    assert(!out.closedWhileWriting)
  }

  test("cancel while the write is blocked: the stream is closed before done fails with a CancellationException") {
    val out              = new TestOutput(blockAt = 1)
    val (observer, _)    = subscribed(out)
    val (atDone, closes) = closesAtDone(out, observer)
    try {
      runInThread(observer.onNext(ByteBuffer.wrap(chunk(1))))
      awaitLatch(out.inWrite, "the write did not start")
      observer.cancel()
      assert(!observer.done.isCompleted, "done completed while the write is blocked")
    }
    finally out.release.countDown()
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    awaitLatch(atDone, "done did not complete")
    assertEquals(closes.get(), 1)
    assertEquals(out.closes.get(), 1)
    assert(!out.closedWhileWriting)
  }

  test("the executor rejects the write: done fails with the rejection, the stream is closed once and the subscription cancelled") {
    val out             = new TestOutput()
    val (observer, sub) = subscribed(out)
    observer.executor = new Executor {
      override def execute(command: Runnable): Unit = throw new RejectedExecutionException("rejected")
    }
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    assert(doneFailure(observer).isInstanceOf[RejectedExecutionException])
    assertEquals(out.closes.get(), 1)
    assertEquals(out.writes.get(), 0)
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
  }

  test("a fatal error of the write fails done, closes the stream and reaches the pool thread") {
    val fatal = new GridFSFatalTestError
    val out   = new TestOutput() {
      override def write(b: Array[Byte], off: Int, len: Int): Unit = throw fatal
    }
    val (observer, sub) = subscribed(out)
    val reachedPool     = new LinkedBlockingQueue[Throwable]()
    observer.executor = new Executor {
      override def execute(command: Runnable): Unit = GridFSIo.Executor.execute {
        () =>
          try command.run()
          catch { case t: Throwable => reachedPool.add(t) }
      }
    }
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    // a Scala Future boxes an Error in an ExecutionException
    val failure = doneFailure(observer)
    assert(failure.isInstanceOf[ExecutionException] && (failure.getCause eq fatal), "done failed with " + failure)
    assertEquals(out.closes.get(), 1)
    val reached = reachedPool.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(reached eq fatal, "the fatal error was swallowed")
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
  }

  test("onNext(null) fails done with a NullPointerException, closes the stream and cancels the subscription") {
    val out             = new TestOutput()
    val (observer, sub) = subscribed(out)
    intercept[NullPointerException](observer.onNext(null))
    assert(doneFailure(observer).isInstanceOf[NullPointerException])
    assertEquals(out.closes.get(), 1)
    assertEquals(out.writes.get(), 0)
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
  }

  test("onError(null) fails done with a NullPointerException and closes the stream once") {
    val out           = new TestOutput()
    val (observer, _) = subscribed(out)
    intercept[NullPointerException](observer.onError(null))
    assert(doneFailure(observer).isInstanceOf[NullPointerException])
    assertEquals(out.closes.get(), 1)
    assertEquals(out.writes.get(), 0)
  }

  test("a publisher that delivers one chunk more than requested ends the download with an IllegalStateException") {
    val out             = new TestOutput(blockAt = 1)
    val (observer, sub) = subscribed(out)
    try {
      observer.onNext(ByteBuffer.wrap(chunk(1)))
      awaitLatch(out.inWrite, "the write did not start")
      // the demand of 1 is used by the first chunk, this one is not requested
      observer.onNext(ByteBuffer.wrap(chunk(2)))
      awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
      // the violation does not touch the running write: the stream stays open and done stays open
      assert(!observer.done.isCompleted, "done completed while the write is blocked")
      assertEquals(out.closes.get(), 0)
    }
    finally out.release.countDown()
    assert(doneFailure(observer).isInstanceOf[IllegalStateException])
    assertEquals(out.writes.get(), 1)
    assertEquals(out.closes.get(), 1)
    assert(!out.closedWhileWriting)
  }

  test("cancel does not wait for a running request: the subscription is cancelled once, after that request, and not requested again") {
    val out      = new TestOutput()
    val sub      = new StubSubscription(() => out.finishedWrites.get(), blockRequestAt = 2)
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(sub)
    try {
      // the pool thread requests the next chunk after the write and blocks in it
      observer.onNext(ByteBuffer.wrap(chunk(1)))
      awaitLatch(sub.inRequest, "the second request did not start")
      val cancelled = runInThread(observer.cancel())
      awaitLatch(cancelled, "cancel() waits for the running request")
      assertEquals(sub.unsubscribes.get(), 0)
    }
    finally sub.releaseRequest.countDown()
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    assertEquals(sub.unsubscribes.get(), 1)
    assertEquals(sub.allRequests, List(1L, 1L))
    assertEquals(out.closes.get(), 1)
    assert(!sub.overlapped, "request and unsubscribe overlapped")
  }

  test("request and unsubscribe never overlap, however many cancels and errors arrive during a request") {
    val out      = new TestOutput()
    val sub      = new StubSubscription(() => out.finishedWrites.get(), blockRequestAt = 2)
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(sub)
    try {
      observer.onNext(ByteBuffer.wrap(chunk(1)))
      awaitLatch(sub.inRequest, "the second request did not start")
      val first  = runInThread(observer.cancel())
      val thrown = new LinkedBlockingQueue[Throwable]()
      val second = runInThread(
        try observer.onNext(null)
        catch { case t: NullPointerException => thrown.add(t) }
      )
      awaitLatch(first, "cancel() waits for the running request")
      awaitLatch(second, "onNext(null) waits for the running request")
      assertEquals(thrown.size(), 1, "onNext(null) did not throw a NullPointerException")
    }
    finally sub.releaseRequest.countDown()
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    Await.ready(observer.done, timeoutSeconds.seconds)
    assertEquals(sub.unsubscribes.get(), 1)
    assert(!sub.overlapped, "request and unsubscribe overlapped")
  }

  test("a request that fails after a write ends the download: done fails, one unsubscribe, no further request") {
    val out      = new TestOutput()
    val boom     = new IllegalStateException("request failed")
    val sub      = new StubSubscription(duringRequest = (_, n) => if (n == 2) throw boom)
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(sub)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    assert(doneFailure(observer) eq boom)
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    assertEquals(sub.unsubscribes.get(), 1)
    assertEquals(sub.allRequests, List(1L, 1L))
    assertEquals(out.closes.get(), 1)
  }

  test("a request that fails in onSubscribe ends the download: done fails, one unsubscribe") {
    val out      = new TestOutput()
    val boom     = new IllegalStateException("request failed")
    val sub      = new StubSubscription(duringRequest = (_, _) => throw boom)
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(sub)
    assert(doneFailure(observer) eq boom)
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    assertEquals(sub.unsubscribes.get(), 1)
    assertEquals(sub.allRequests, List(1L))
    assertEquals(out.closes.get(), 1)
  }

  test("cancel() inside a request: the subscription is cancelled once, only after the request returned") {
    val out          = new TestOutput()
    val observer     = GridFSStreamObserver(out)
    val unsubsInside = new AtomicInteger(-1)
    val sub          = new StubSubscription(duringRequest =
      (stub, n) =>
        if (n == 2) {
          observer.cancel()
          unsubsInside.set(stub.unsubscribes.get())
        }
    )
    observer.onSubscribe(sub)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    awaitLatch(sub.unsubscribed, "the subscription was not cancelled")
    assert(doneFailure(observer).isInstanceOf[CancellationException])
    assertEquals(unsubsInside.get(), 0)
    assertEquals(sub.unsubscribes.get(), 1)
    assertEquals(sub.allRequests, List(1L, 1L))
    assert(!sub.overlapped, "request and unsubscribe overlapped")
    assertEquals(out.closes.get(), 1)
  }

  test("onError inside a request: done fails with that error, the subscription is not cancelled again and nothing overlaps") {
    val out        = new TestOutput()
    val observer   = GridFSStreamObserver(out)
    val boom       = new IllegalStateException("boom")
    val insideDone = new CountDownLatch(1)
    val sub        = new StubSubscription(duringRequest =
      (_, n) =>
        if (n == 2) {
          try observer.onError(boom)
          finally insideDone.countDown()
        }
    )
    observer.onSubscribe(sub)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    awaitLatch(insideDone, "the second request did not run")
    assert(doneFailure(observer) eq boom)
    assertEquals(sub.unsubscribes.get(), 0)
    assert(!sub.overlapped, "request and unsubscribe overlapped")
    assertEquals(out.closes.get(), 1)
  }

  test("a fatal error of close in onComplete without a write in flight reaches the pool thread's uncaught handler and fails done") {
    val fatal = new GridFSFatalTestError
    val out   = new TestOutput() {
      override def close(): Unit = throw fatal
    }
    val (observer, _) = subscribed(out)
    val uncaught      = new LinkedBlockingQueue[Throwable]()
    val previous      = Thread.getDefaultUncaughtExceptionHandler
    Thread.setDefaultUncaughtExceptionHandler(
      (_, t) => uncaught.add(t)
    )
    try {
      // the close runs on the pool: onComplete itself returns normally
      observer.onComplete()
      val failure = doneFailure(observer)
      assert(failure.isInstanceOf[ExecutionException] && (failure.getCause eq fatal), "done failed with " + failure)
      // other pool threads may report unrelated errors meanwhile: wait for this one
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
      var found    = false
      while (!found && System.nanoTime() < deadline) {
        val reported = uncaught.poll(100, TimeUnit.MILLISECONDS)
        found = reported eq fatal
      }
      assert(found, "the uncaught handler did not receive the fatal error")
    }
    finally Thread.setDefaultUncaughtExceptionHandler(previous)
  }

  test("onNext without onSubscribe fails done with an IllegalStateException and writes nothing") {
    val out      = new TestOutput()
    val observer = GridFSStreamObserver(out)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    assert(doneFailure(observer).isInstanceOf[IllegalStateException])
    assertEquals(out.writes.get(), 0)
    assertEquals(out.closes.get(), 1)
  }

  test("a second onSubscribe is cancelled and the first subscription stays active") {
    val out      = new TestOutput()
    val observer = GridFSStreamObserver(out)
    val first    = new StubSubscription(
      () => out.finishedWrites.get()
    )
    val second = new StubSubscription()
    observer.onSubscribe(first)
    observer.onSubscribe(second)
    assertEquals(second.unsubscribes.get(), 1)
    assertEquals(second.allRequests, List.empty[Long])
    assertEquals(first.unsubscribes.get(), 0)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    observer.onComplete()
    assertEquals(doneLength(observer), 4L)
    assertEquals(first.unsubscribes.get(), 0)
    assertEquals(out.closes.get(), 1)
  }
}
