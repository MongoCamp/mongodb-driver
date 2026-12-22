package dev.mongocamp.driver.mongodb.gridfs

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription

class GridFSStreamObservableIoSuite extends munit.FunSuite {

  private val timeoutSeconds = 5L

  private class QueueObserver extends Observer[ByteBuffer] {
    val buffers                              = new LinkedBlockingQueue[ByteBuffer]()
    val threadNames                          = new LinkedBlockingQueue[String]()
    val errors                               = new LinkedBlockingQueue[Throwable]()
    val concurrentOnNext                     = new AtomicBoolean(false)
    val completes                            = new AtomicInteger(0)
    val completed                            = new CountDownLatch(1)
    private val inOnNext                     = new AtomicInteger(0)
    @volatile var subscription: Subscription = null

    override def onSubscribe(s: Subscription): Unit = subscription = s

    override def onNext(b: ByteBuffer): Unit = {
      if (inOnNext.incrementAndGet() != 1) concurrentOnNext.set(true)
      threadNames.add(Thread.currentThread().getName)
      buffers.add(b)
      inOnNext.decrementAndGet()
    }

    override def onError(t: Throwable): Unit = errors.add(t)

    override def onComplete(): Unit = {
      completes.incrementAndGet()
      completed.countDown()
    }
  }

  // requests in onSubscribe and stays there until the latch is released: onNext must not overtake it
  private class OrderObserver(hold: CountDownLatch) extends QueueObserver {
    @volatile var inOnSubscribe = false
    val overtaken               = new AtomicBoolean(false)

    override def onSubscribe(s: Subscription): Unit = {
      inOnSubscribe = true
      try {
        super.onSubscribe(s)
        s.request(1)
        hold.await(10, TimeUnit.SECONDS)
      }
      finally inOnSubscribe = false
    }

    override def onNext(b: ByteBuffer): Unit = {
      if (inOnSubscribe) overtaken.set(true)
      super.onNext(b)
    }
  }

  private class CountingStream(data: Array[Byte], beforeRead: () => Unit = () => ()) extends ByteArrayInputStream(data) {
    val closes = new AtomicInteger(0)

    override def read(b: Array[Byte]): Int = {
      beforeRead()
      super.read(b)
    }

    override def close(): Unit = {
      closes.incrementAndGet()
      super.close()
    }
  }

  private def runInThread(body: => Unit): CountDownLatch = {
    val done   = new CountDownLatch(1)
    val thread = new Thread(
      () =>
        try body
        finally done.countDown()
    )
    thread.setDaemon(true)
    thread.start()
    done
  }

  // munit's intercept rethrows fatal errors, so the check is written by hand
  private def thrownLinkageError(body: => Unit): Option[LinkageError] =
    try { body; None }
    catch { case e: LinkageError => Some(e) }

  // the cancel closes the stream as a task on the I/O pool: wait for it
  private def awaitCloses(stream: CountingStream, expected: Int, clue: String): Unit = {
    val deadline = System.nanoTime() + timeoutSeconds * 1000000000L
    while (stream.closes.get() < expected && System.nanoTime() < deadline) Thread.sleep(10)
    assertEquals(stream.closes.get(), expected, clue)
  }

  private def awaitLatch(latch: CountDownLatch, clue: String): Unit = {
    // the wait must not run inside `assert`: munit synchronizes its assert on the suite, so a thread that asserts meanwhile would block until the wait ends
    val reached = latch.await(timeoutSeconds, TimeUnit.SECONDS)
    assert(reached, clue)
  }

  test("request(1) reads and emits on an I/O pool thread, not on the calling thread") {
    val readThreads = new LinkedBlockingQueue[String]()
    val stream      = new CountingStream(Array[Byte](1, 2, 3, 4), () => readThreads.add(Thread.currentThread().getName))
    val observer    = new QueueObserver
    val observable  = GridFSStreamObservable(stream, 4)
    observable.subscribe(observer)
    val callerName = Thread.currentThread().getName
    observer.subscription.request(1)
    val polled1 = observer.buffers.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(polled1 != null, "onNext was not delivered")
    val onNextThread = observer.threadNames.poll()
    val readThread   = readThreads.poll()
    assert(onNextThread.startsWith("mongocamp-gridfs-io-"), "onNext ran on " + onNextThread)
    assert(readThread.startsWith("mongocamp-gridfs-io-"), "read ran on " + readThread)
    assertNotEquals(onNextThread, callerName)
  }

  test("request does not block on a blocked read") {
    val release  = new CountDownLatch(1)
    val stream   = new CountingStream(Array[Byte](1, 2, 3, 4), () => release.await(10, TimeUnit.SECONDS))
    val observer = new QueueObserver
    GridFSStreamObservable(stream, 4).subscribe(observer)
    try {
      val returned = runInThread(observer.subscription.request(1))
      awaitLatch(returned, "request(1) did not return while the read was blocked")
    }
    finally release.countDown()
    val polled2 = observer.buffers.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(polled2 != null, "onNext was not delivered after the read was released")
  }

  private def cancelWhileReadIsBlocked(configure: GridFSStreamObservable => Unit): Unit = {
    val readStarted = new CountDownLatch(1)
    val closed      = new CountDownLatch(1)
    val readEnded   = new CountDownLatch(1)
    // like a socket or a pipe: the read blocks until the stream is closed and then fails
    val stream = new CountingStream(Array[Byte](1, 2, 3, 4)) {
      override def read(b: Array[Byte]): Int =
        try {
          readStarted.countDown()
          closed.await(10, TimeUnit.SECONDS)
          if (closes.get() > 0) throw new IOException("Stream closed")
          super.read(b)
        }
        finally readEnded.countDown()

      override def close(): Unit = {
        super.close()
        closed.countDown()
      }
    }
    val observer   = new QueueObserver
    val observable = GridFSStreamObservable(stream, 4)
    configure(observable)
    observable.subscribe(observer)
    runInThread(observer.subscription.request(1))
    awaitLatch(readStarted, "read did not start")
    val cancelled = runInThread(observer.subscription.unsubscribe())
    awaitLatch(cancelled, "unsubscribe blocked on the running read")
    // the close releases the blocked read at once
    awaitLatch(readEnded, "the close did not release the blocked read")
    awaitCloses(stream, 1, "stream is closed by the cancel")
    val polled6 = observer.buffers.poll(500, TimeUnit.MILLISECONDS)
    assertEquals(polled6, null, "onNext after cancel")
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
    assert(observer.errors.isEmpty, "onError after cancel")
  }

  test("cancel while a read is blocked (default executor): closed once, no onNext, no deadlock") {
    cancelWhileReadIsBlocked(
      _ => ()
    )
  }

  test("cancel while a read is blocked (direct executor): closed once, no onNext, no deadlock") {
    cancelWhileReadIsBlocked(
      o => o.executor = (r: Runnable) => r.run()
    )
  }

  test("the close after a cancel runs on an I/O pool thread, not on the cancelling thread") {
    val closeThreads = new LinkedBlockingQueue[String]()
    val stream       = new CountingStream(Array[Byte](1, 2, 3, 4)) {
      override def close(): Unit = {
        closeThreads.add(Thread.currentThread().getName)
        super.close()
      }
    }
    val observer = new QueueObserver
    GridFSStreamObservable(stream, 4).subscribe(observer)
    val callerName = Thread.currentThread().getName
    observer.subscription.unsubscribe()
    val closeThread = closeThreads.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(closeThread != null, "the stream was not closed")
    assert(closeThread.startsWith("mongocamp-gridfs-io-"), "close ran on " + closeThread)
    assertNotEquals(closeThread, callerName)
    awaitCloses(stream, 1, "stream is closed exactly once")
  }

  test("a cancel with a close that does not release the read: no onNext when the blocked read returns data later") {
    val readStarted = new CountDownLatch(1)
    val release     = new CountDownLatch(1)
    val stream      = new CountingStream(Array[Byte](1, 2, 3, 4)) {
      override def read(b: Array[Byte]): Int = {
        readStarted.countDown()
        release.await(10, TimeUnit.SECONDS)
        super.read(b)
      }

      // a no-op close: the blocked read is not interrupted
      override def close(): Unit = closes.incrementAndGet()
    }
    val observer = new QueueObserver
    GridFSStreamObservable(stream, 4).subscribe(observer)
    runInThread(observer.subscription.request(1))
    awaitLatch(readStarted, "read did not start")
    observer.subscription.unsubscribe()
    awaitCloses(stream, 1, "stream is closed by the cancel")
    release.countDown()
    val polled = observer.buffers.poll(500, TimeUnit.MILLISECONDS)
    assertEquals(polled, null, "onNext after cancel")
    assert(observer.errors.isEmpty && observer.completes.get() == 0, "signal after cancel")
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
  }

  test("a read error closes the stream before onError is signalled") {
    val closedAtError = new AtomicBoolean(false)
    val stream        = new CountingStream(Array[Byte](1, 2, 3, 4)) {
      override def read(b: Array[Byte]): Int = throw new IOException("read failed")
    }
    val observer = new QueueObserver {
      override def onError(t: Throwable): Unit = {
        closedAtError.set(stream.closes.get() == 1)
        super.onError(t)
      }
    }
    GridFSStreamObservable(stream, 4).subscribe(observer)
    observer.subscription.request(1)
    val error = observer.errors.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(error != null, "onError was not delivered")
    assert(closedAtError.get(), "the stream was not closed when onError ran")
    assertEquals(stream.closes.get(), 1)
  }

  test("100 requests of 1 from 4 threads deliver every chunk once, in order, never two onNext at once") {
    val data     = (0 until 100).map(_.toByte).toArray
    val observer = new QueueObserver
    GridFSStreamObservable(new CountingStream(data), 1).subscribe(observer)
    val start   = new CountDownLatch(1)
    val workers = (1 to 4).map(
      _ =>
        runInThread {
          start.await();
          (1 to 25).foreach(
            _ => observer.subscription.request(1)
          )
        }
    )
    start.countDown()
    workers.foreach(awaitLatch(_, "requesting thread did not finish"))
    val received = (1 to 100).map {
      _ =>
        val buffer = observer.buffers.poll(timeoutSeconds, TimeUnit.SECONDS)
        assert(buffer != null, "fewer than 100 chunks delivered")
        buffer.get(0).toInt
    }
    assertEquals(received.toList, (0 until 100).toList)
    assert(!observer.concurrentOnNext.get(), "two onNext calls ran at the same time")
    val polled7 = observer.buffers.poll(500, TimeUnit.MILLISECONDS)
    assertEquals(polled7, null, "more than 100 chunks delivered")
  }

  test("a fatal error thrown by the subscriber on the pool closes the stream, is not signalled as onError and reaches the pool thread") {
    val stream     = new CountingStream(Array[Byte](1, 2, 3, 4, 5, 6, 7, 8))
    val fatals     = new LinkedBlockingQueue[Throwable]()
    val observable = GridFSStreamObservable(stream, 4)
    // the pool thread would only print the error: the wrapper records it and rethrows nothing
    observable.executor = (r: Runnable) =>
      GridFSIo.Executor.execute(
        () =>
          try r.run()
          catch { case e: LinkageError => fatals.add(e) }
      )
    val observer = new QueueObserver {
      override def onNext(b: ByteBuffer): Unit = {
        super.onNext(b)
        throw new LinkageError("fatal")
      }
    }
    observable.subscribe(observer)
    observer.subscription.request(2)
    val fatal = fatals.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(fatal.isInstanceOf[LinkageError], "the fatal error was swallowed")
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
    assert(observer.subscription.isUnsubscribed)
    assert(!observable.isPublishing.get())
    assert(observer.errors.isEmpty, "onError after a fatal error")
    assertEquals(observer.buffers.size(), 1, "onNext after a fatal error")
  }

  test("onNext does not start before onSubscribe has returned") {
    val hold       = new CountDownLatch(1)
    val observer   = new OrderObserver(hold)
    val observable = GridFSStreamObservable(new CountingStream(Array[Byte](1, 2, 3, 4)), 4)
    val subscribed = runInThread(observable.subscribe(observer))
    try {
      val early = observer.buffers.poll(300, TimeUnit.MILLISECONDS)
      assertEquals(early, null, "onNext arrived while onSubscribe was running")
    }
    finally hold.countDown()
    awaitLatch(subscribed, "subscribe did not return")
    val polled3 = observer.buffers.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(polled3 != null, "onNext was not delivered after onSubscribe")
    assert(!observer.overtaken.get(), "onNext ran inside onSubscribe")
  }

  test("a fatal error while reading is signalled as onError, then rethrown on the pool") {
    val stream = new CountingStream(Array[Byte](1, 2, 3, 4)) {
      override def read(b: Array[Byte]): Int = throw new LinkageError("read")
    }
    val fatals     = new LinkedBlockingQueue[Throwable]()
    val observable = GridFSStreamObservable(stream, 4)
    observable.executor = (r: Runnable) =>
      GridFSIo.Executor.execute(
        () =>
          try r.run()
          catch { case e: LinkageError => fatals.add(e) }
      )
    val observer = new QueueObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    val error = observer.errors.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(error.isInstanceOf[LinkageError], "onError got " + error)
    val polled4 = fatals.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(polled4 != null, "the fatal error was swallowed")
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
    assert(!observable.isPublishing.get())
  }

  test("a fatal error while reading with a direct executor is signalled as onError and propagates to the caller of request") {
    val stream = new CountingStream(Array[Byte](1, 2, 3, 4)) {
      override def read(b: Array[Byte]): Int = throw new LinkageError("read")
    }
    val observable = GridFSStreamObservable(stream, 4)
    observable.executor = (r: Runnable) => r.run()
    val observer = new QueueObserver
    observable.subscribe(observer)
    assert(thrownLinkageError(observer.subscription.request(1)).isDefined, "the fatal error did not reach the caller of request")
    assert(observer.errors.poll().isInstanceOf[LinkageError])
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
  }

  test("an exception thrown by onError is logged and does not kill the drain") {
    val stream = new CountingStream(Array[Byte](1, 2, 3, 4)) {
      override def read(b: Array[Byte]): Int = throw new IOException("read")
    }
    val thrown     = new LinkedBlockingQueue[Throwable]()
    val failed     = new CountDownLatch(1)
    val observable = GridFSStreamObservable(stream, 4)
    observable.executor = (r: Runnable) =>
      GridFSIo.Executor.execute(
        () =>
          try r.run()
          catch { case e: Throwable => thrown.add(e) }
      )
    val observer = new QueueObserver {
      override def onError(t: Throwable): Unit = {
        failed.countDown()
        throw new IllegalStateException("onError")
      }
    }
    observable.subscribe(observer)
    observer.subscription.request(1)
    awaitLatch(failed, "onError was not called")
    val polled8 = thrown.poll(300, TimeUnit.MILLISECONDS)
    assertEquals(polled8, null, "the exception of onError escaped")
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
  }

  private def requestWithInvalidDemand(n: Long): Unit = {
    val stream     = new CountingStream(Array[Byte](1, 2, 3, 4))
    val observable = GridFSStreamObservable(stream, 4)
    val observer   = new QueueObserver
    observable.subscribe(observer)
    observer.subscription.request(n)
    val error = observer.errors.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(error.isInstanceOf[IllegalArgumentException], "onError got " + error)
    assertEquals(observer.buffers.size(), 0)
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
  }

  test("request(0) signals onError (rule 3.9)") {
    requestWithInvalidDemand(0)
  }

  test("request(-1) signals onError (rule 3.9)") {
    requestWithInvalidDemand(-1)
  }

  test("request(1) inside onNext on the pool delivers every chunk in order and onComplete once") {
    val data     = Array[Byte](1, 2, 3, 4, 5)
    val observer = new QueueObserver {
      override def onNext(b: ByteBuffer): Unit = {
        super.onNext(b)
        subscription.request(1)
      }
    }
    GridFSStreamObservable(new CountingStream(data), 1).subscribe(observer)
    observer.subscription.request(1)
    awaitLatch(observer.completed, "onComplete was not delivered")
    assertEquals(
      (1 to 5)
        .map(
          _ => observer.buffers.poll().get(0).toInt
        )
        .toList,
      List(1, 2, 3, 4, 5)
    )
    assertEquals(observer.buffers.size(), 0)
    assert(!observer.concurrentOnNext.get())
    assertEquals(observer.completes.get(), 1)
    assert(observer.errors.isEmpty)
  }

  test("copy keeps the executor") {
    val custom: Executor = (r: Runnable) => r.run()
    val observable       = GridFSStreamObservable(new CountingStream(Array[Byte](1)), 4)
    observable.executor = custom
    assert(observable.copy().executor eq custom)
    assert(observable.copy(bufferSize = 8).executor eq custom)
  }

  test("a rejected execution signals onError and closes the stream") {
    val stream     = new CountingStream(Array[Byte](1, 2, 3, 4))
    val observable = GridFSStreamObservable(stream, 4)
    observable.executor = (_: Runnable) => throw new RejectedExecutionException("full")
    val observer = new QueueObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    val error = observer.errors.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(error.isInstanceOf[RejectedExecutionException], "onError got " + error)
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
    assert(observer.subscription.isUnsubscribed)
  }

  test("eager variant: a second subscriber still gets onError") {
    val stream     = new CountingStream(Array[Byte](1, 2, 3, 4))
    val observable = GridFSStreamObservable(stream: InputStream, 4)
    val first      = new QueueObserver
    val second     = new QueueObserver
    observable.subscribe(first)
    observable.subscribe(second)
    second.subscription.request(1)
    val error = second.errors.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(error.isInstanceOf[IllegalStateException], "second subscriber got " + error)
    assertEquals(second.buffers.size(), 0)
    first.subscription.unsubscribe()
  }

  // the observer cancels or fails inside onSubscribe after having requested: no read, no signal, the stream is closed once
  private def assertEndedInOnSubscribe(observer: QueueObserver, stream: CountingStream, reads: AtomicInteger, observable: GridFSStreamObservable): Unit = {
    val polled9 = observer.buffers.poll(300, TimeUnit.MILLISECONDS)
    assertEquals(polled9, null, "onNext after cancel in onSubscribe")
    assertEquals(reads.get(), 0, "read after cancel in onSubscribe")
    awaitCloses(stream, 1, "stream is closed exactly once")
    assert(observer.errors.isEmpty && observer.completes.get() == 0, "signal after cancel in onSubscribe")
    assert(!observable.isPublishing.get())
  }

  test("request(0) inside onSubscribe signals onError only after onSubscribe has returned") {
    val returned = new AtomicBoolean(false)
    val early    = new AtomicBoolean(false)
    val observer = new QueueObserver {
      override def onSubscribe(s: Subscription): Unit = {
        super.onSubscribe(s)
        s.request(0)
        returned.set(true)
      }

      override def onError(t: Throwable): Unit = {
        if (!returned.get()) early.set(true)
        super.onError(t)
      }
    }
    val stream = new CountingStream(Array[Byte](1, 2, 3, 4))
    GridFSStreamObservable(stream, 4).subscribe(observer)
    val error = observer.errors.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(error.isInstanceOf[IllegalArgumentException], "onError got " + error)
    assert(!early.get(), "onError ran inside onSubscribe")
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
  }

  test("request(1) then unsubscribe inside onSubscribe: no read, no onNext, stream closed once") {
    val reads    = new AtomicInteger(0)
    val stream   = new CountingStream(Array[Byte](1, 2, 3, 4), () => { reads.incrementAndGet(); () })
    val observer = new QueueObserver {
      override def onSubscribe(s: Subscription): Unit = {
        super.onSubscribe(s)
        s.request(1)
        s.unsubscribe()
      }
    }
    val observable = GridFSStreamObservable(stream, 4)
    observable.subscribe(observer)
    assertEndedInOnSubscribe(observer, stream, reads, observable)
  }

  test("request(1) then a NonFatal throw inside onSubscribe: no read, no onNext, stream closed once") {
    val reads    = new AtomicInteger(0)
    val stream   = new CountingStream(Array[Byte](1, 2, 3, 4), () => { reads.incrementAndGet(); () })
    val observer = new QueueObserver {
      override def onSubscribe(s: Subscription): Unit = {
        super.onSubscribe(s)
        s.request(1)
        throw new IllegalStateException("no")
      }
    }
    val observable = GridFSStreamObservable(stream, 4)
    observable.subscribe(observer)
    assertEndedInOnSubscribe(observer, stream, reads, observable)
  }

  test("request(1) inside onSubscribe with a rejecting executor signals onError once, after onSubscribe") {
    val returned = new AtomicBoolean(false)
    val early    = new AtomicBoolean(false)
    val observer = new QueueObserver {
      override def onSubscribe(s: Subscription): Unit = {
        super.onSubscribe(s)
        s.request(1)
        returned.set(true)
      }

      override def onError(t: Throwable): Unit = {
        if (!returned.get()) early.set(true)
        super.onError(t)
      }
    }
    val stream     = new CountingStream(Array[Byte](1, 2, 3, 4))
    val observable = GridFSStreamObservable(stream, 4)
    observable.executor = (_: Runnable) => throw new RejectedExecutionException("full")
    observable.subscribe(observer)
    val rejected = observer.errors.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(rejected.isInstanceOf[RejectedExecutionException])
    val polled10 = observer.errors.poll(300, TimeUnit.MILLISECONDS)
    assertEquals(polled10, null, "onError more than once")
    assert(!early.get(), "onError ran inside onSubscribe")
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
  }

  test("lazy variant: open() runs on an I/O pool thread") {
    val openThreads = new LinkedBlockingQueue[String]()
    val observer    = new QueueObserver
    val observable  = GridFSStreamObservable(
      () => {
        openThreads.add(Thread.currentThread().getName)
        new ByteArrayInputStream(Array[Byte](1, 2, 3, 4))
      },
      4
    )
    observable.subscribe(observer)
    val polled11 = openThreads.poll(300, TimeUnit.MILLISECONDS)
    assertEquals(polled11, null, "open() ran before the first request")
    observer.subscription.request(1)
    val polled5 = observer.buffers.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(polled5 != null, "onNext was not delivered")
    val openThread = openThreads.poll()
    assert(openThread != null && openThread.startsWith("mongocamp-gridfs-io-"), "open() ran on " + openThread)
  }

  test("a fatal error thrown by onSubscribe reaches the caller of subscribe, ends the subscription and closes the stream") {
    val stream     = new CountingStream(Array[Byte](1, 2, 3, 4))
    val observable = GridFSStreamObservable(stream: InputStream, 4)
    val observer   = new QueueObserver {
      override def onSubscribe(s: Subscription): Unit = {
        super.onSubscribe(s)
        throw new LinkageError("fatal")
      }
    }
    assert(thrownLinkageError(observable.subscribe(observer)).isDefined, "the fatal error was swallowed")
    assert(!observable.isPublishing.get())
    assertEquals(stream.closes.get(), 1, "stream is closed exactly once")
    assert(observer.subscription.isUnsubscribed)
  }
}
