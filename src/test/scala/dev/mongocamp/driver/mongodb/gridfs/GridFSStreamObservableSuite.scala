package dev.mongocamp.driver.mongodb.gridfs

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.collection.mutable.ArrayBuffer

class GridFSStreamObservableSuite extends munit.FunSuite {

  private class CloseTrackingInputStream(data: Array[Byte]) extends ByteArrayInputStream(data) {
    val closed = new AtomicBoolean(false)

    override def close(): Unit = {
      closed.set(true)
      super.close()
    }
  }

  private class CollectingObserver extends Observer[ByteBuffer] {
    val buffers                    = ArrayBuffer[ByteBuffer]()
    var completed                  = false
    var error: Option[Throwable]   = None
    var subscription: Subscription = null

    override def onSubscribe(s: Subscription): Unit = subscription = s

    var onNextHook: ByteBuffer => Unit = _ => ()

    override def onNext(b: ByteBuffer): Unit = {
      buffers += b
      onNextHook(b)
    }

    override def onError(t: Throwable): Unit = error = Some(t)

    override def onComplete(): Unit = completed = true
  }

  // the existing tests assert synchronously, so they run the drain on the calling thread instead of the I/O pool
  private def direct(observable: GridFSStreamObservable): GridFSStreamObservable = {
    observable.executor = (r: Runnable) => r.run()
    observable
  }

  private def bytes(n: Int): Array[Byte] = (0 until n)
    .map(
      i => ('a' + (i / 8)).toByte
    )
    .toArray

  test("a non-positive bufferSize is rejected") {
    List(0, -1).foreach {
      size =>
        intercept[IllegalArgumentException](direct(GridFSStreamObservable(new ByteArrayInputStream(bytes(8)), size)))
        intercept[IllegalArgumentException](direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(8)), size)))
        intercept[IllegalArgumentException](direct(GridFSStreamObservable(new ByteArrayInputStream(bytes(8)), 8)).copy(bufferSize = size))
    }
  }

  // characterization
  test("isPublishing is true while subscribed and false after completion") {
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(16)), 8))
    val observer   = new CollectingObserver
    assert(!observable.isPublishing.get())
    observable.subscribe(observer)
    assert(observable.isPublishing.get())
    observer.subscription.request(10)
    assert(observer.completed)
    assert(!observable.isPublishing.get())
  }

  // characterization
  test("isPublishing is false after cancel") {
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(16)), 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    assert(observable.isPublishing.get())
    observer.subscription.unsubscribe()
    assert(!observable.isPublishing.get())
  }

  // characterization
  test("isPublishing is false after a failure") {
    val failing = new InputStream {
      override def read(): Int = throw new java.io.IOException("boom")
    }
    val observable = direct(GridFSStreamObservable(() => failing, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    assert(observable.isPublishing.get())
    observer.subscription.request(1)
    assert(observer.error.isDefined)
    assert(!observable.isPublishing.get())
  }

  test("a non-positive chunkSizeBytes throws before an observable is returned") {
    intercept[IllegalArgumentException](
      dev.mongocamp.driver.mongodb.test.TestDatabase.ImageFilesDAO.insertOne("chunk-test", new ByteArrayInputStream(bytes(8)), chunkSizeBytes = 0)
    )
    val file = better.files.File.newTemporaryFile("chunk-test", ".bin")
    try
      intercept[IllegalArgumentException](dev.mongocamp.driver.mongodb.test.TestDatabase.ImageFilesDAO.uploadFile("chunk-test", file, chunkSizeBytes = -1))
    finally file.delete(true)
  }

  test("stream is not opened before subscribe") {
    var opened                  = false
    val open: () => InputStream = () => {
      opened = true
      new ByteArrayInputStream(bytes(16))
    }
    val observable = direct(GridFSStreamObservable(open, 8))
    assert(!opened)
    val observer = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    assert(opened)
  }

  test("unsubscribe closes the input stream") {
    val in         = new CloseTrackingInputStream(bytes(32))
    val observable = direct(GridFSStreamObservable(() => in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    observer.subscription.unsubscribe()
    assert(in.closed.get())
    assert(observer.subscription.isUnsubscribed)
  }

  test("unsubscribe before the first request does not open the stream") {
    var opened     = false
    val observable = direct(GridFSStreamObservable(() => { opened = true; new ByteArrayInputStream(bytes(8)) }, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.unsubscribe()
    assert(!opened)
  }

  test("request(3) emits three buffers") {
    val in         = new CloseTrackingInputStream(bytes(64))
    val observable = direct(GridFSStreamObservable(() => in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(3)
    assertEquals(observer.buffers.size, 3)
    assert(!observer.completed)
  }

  test("emitted buffers are independent copies") {
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(16)), 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(2)
    val first  = observer.buffers(0)
    val second = observer.buffers(1)
    assertEquals(first.remaining(), 8)
    assertEquals(first.get(0).toChar, 'a')
    assertEquals(second.get(0).toChar, 'b')
  }

  test("onComplete closes the stream") {
    val in         = new CloseTrackingInputStream(bytes(16))
    val observable = direct(GridFSStreamObservable(() => in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(10)
    assertEquals(observer.buffers.size, 2)
    assert(observer.completed)
    assert(in.closed.get())
  }

  test("existing constructor with an InputStream still works") {
    val in         = new CloseTrackingInputStream(bytes(16))
    val observable = direct(GridFSStreamObservable(in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(5)
    assertEquals(observer.buffers.size, 2)
    assert(observer.completed)
    assert(in.closed.get())
  }

  test("default bufferSize still compiles next to the lazy overload") {
    val observable = direct(GridFSStreamObservable(new ByteArrayInputStream(bytes(4))))
    assertEquals(observable.bufferSize, 1024 * 64)
    assertEquals(GridFSStreamObservable(new ByteArrayInputStream(bytes(4)), 8).bufferSize, 8)
  }

  test("lazy variant: every subscription opens a fresh stream") {
    var opens      = 0
    val observable = direct(GridFSStreamObservable(() => { opens += 1; new ByteArrayInputStream(bytes(16)) }, 8))
    val first      = new CollectingObserver
    val second     = new CollectingObserver
    observable.subscribe(first)
    first.subscription.request(10)
    observable.subscribe(second)
    second.subscription.request(10)
    assertEquals(opens, 2)
    assertEquals(first.buffers.size, 2)
    assertEquals(second.buffers.size, 2)
    assert(first.completed && second.completed)
  }

  test("eager variant: a second subscriber gets onError instead of silence") {
    val observable = direct(GridFSStreamObservable(new ByteArrayInputStream(bytes(16)), 8))
    val first      = new CollectingObserver
    val second     = new CollectingObserver
    observable.subscribe(first)
    first.subscription.request(10)
    observable.subscribe(second)
    second.subscription.request(10)
    assert(first.completed)
    assert(second.error.exists(_.isInstanceOf[IllegalStateException]))
    assertEquals(second.buffers.size, 0)
  }

  test("no emission after cancel") {
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(64)), 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    observer.subscription.unsubscribe()
    observer.subscription.request(5)
    assertEquals(observer.buffers.size, 1)
  }

  test("stream is closed exactly once, cancel after complete") {
    var closes = 0
    val in     = new ByteArrayInputStream(bytes(8)) {
      override def close(): Unit = { closes += 1; super.close() }
    }
    val observable = direct(GridFSStreamObservable(() => in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(5)
    observer.subscription.unsubscribe()
    assert(observer.completed)
    assertEquals(closes, 1)
  }

  test("open throwing delivers onError") {
    val failing: () => InputStream = () => throw new java.io.IOException("boom")
    val observable                 = direct(GridFSStreamObservable(failing, 8))
    val observer                   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    assert(observer.error.exists(_.getMessage == "boom"))
    assert(!observer.completed)
  }

  test("request(0) signals IllegalArgumentException and closes") {
    val in         = new CloseTrackingInputStream(bytes(16))
    val observable = direct(GridFSStreamObservable(() => in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    observer.subscription.request(0)
    assert(observer.error.exists(_.isInstanceOf[IllegalArgumentException]))
    assert(in.closed.get())
  }

  test("re-entrant request(1) from onNext delivers all buffers without stack overflow") {
    val count      = 20000
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(new Array[Byte](count)), 1))
    val observer   = new CollectingObserver
    observer.onNextHook = _ => observer.subscription.request(1)
    observable.subscribe(observer)
    observer.subscription.request(1)
    assertEquals(observer.buffers.size, count)
    assert(observer.completed)
  }

  test("subscribe, unsubscribe before any request, the eager stream is closed") {
    val in         = new CloseTrackingInputStream(bytes(16))
    val observable = direct(GridFSStreamObservable(in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.unsubscribe()
    assert(in.closed.get())
  }

  test("isPublishing reflects active subscriptions") {
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(8)), 8))
    val first      = new CollectingObserver
    val second     = new CollectingObserver
    observable.subscribe(first)
    observable.subscribe(second)
    first.subscription.unsubscribe()
    assert(observable.isPublishing.get())
    second.subscription.unsubscribe()
    assert(!observable.isPublishing.get())
  }

  test("request(0) before the first request signals IllegalArgumentException (lazy, never opens)") {
    var opened     = false
    val observable = direct(GridFSStreamObservable(() => { opened = true; new ByteArrayInputStream(bytes(16)) }, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(0)
    assert(observer.error.exists(_.isInstanceOf[IllegalArgumentException]))
    assert(!opened)
    assert(observer.subscription.isUnsubscribed)
    assert(!observable.isPublishing.get())
  }

  test("request(-1) before the first request signals IllegalArgumentException and closes the eager stream") {
    val in         = new CloseTrackingInputStream(bytes(16))
    val observable = direct(GridFSStreamObservable(in, 8))
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(-1)
    assert(observer.error.exists(_.isInstanceOf[IllegalArgumentException]))
    assert(in.closed.get())
    assertEquals(observer.buffers.size, 0)
  }

  test("isPublishing returns to false after complete, error and cancel") {
    val completing = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(8)), 8))
    val first      = new CollectingObserver
    completing.subscribe(first)
    assert(completing.isPublishing.get())
    first.subscription.request(10)
    assert(!completing.isPublishing.get())

    val failing = direct(GridFSStreamObservable((() => throw new java.io.IOException("boom")): () => InputStream, 8))
    val second  = new CollectingObserver
    failing.subscribe(second)
    second.subscription.request(1)
    assert(!failing.isPublishing.get())

    val cancelled = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(8)), 8))
    val third     = new CollectingObserver
    cancelled.subscribe(third)
    third.subscription.unsubscribe()
    assert(!cancelled.isPublishing.get())
  }

  test("a throwing onSubscribe is not rethrown, the subscription is cancelled and isPublishing is not stuck") {
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(8)), 8))
    val observer   = new CollectingObserver {
      override def onSubscribe(s: Subscription): Unit = throw new IllegalStateException("no")
    }
    observable.subscribe(observer)
    assert(!observable.isPublishing.get())
  }

  // munit's intercept rethrows fatal errors, so the check is written by hand
  private def assertLinkageError(body: => Unit): Unit = {
    val thrown = try { body; None }
    catch { case e: LinkageError => Some(e) }
    assert(thrown.isDefined, "the fatal LinkageError must not be swallowed")
  }

  test("a fatal error thrown by the subscriber is not swallowed") {
    val onSubscribeFatal = new CollectingObserver {
      override def onSubscribe(s: Subscription): Unit = throw new LinkageError("fatal")
    }
    assertLinkageError(direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(8)), 8)).subscribe(onSubscribeFatal))
    val onNextFatal = new CollectingObserver
    onNextFatal.onNextHook = _ => throw new LinkageError("fatal")
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(8)), 8))
    observable.subscribe(onNextFatal)
    assertLinkageError(onNextFatal.subscription.request(1))
    val onCompleteFatal = new CollectingObserver {
      override def onComplete(): Unit = throw new LinkageError("fatal")
    }
    val other = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(0)), 8))
    other.subscribe(onCompleteFatal)
    assertLinkageError(onCompleteFatal.subscription.request(1))
  }

  test("copy keeps the lazy behaviour: every subscription of the copy opens its own stream") {
    var opens      = 0
    val observable = direct(GridFSStreamObservable(() => { opens += 1; new ByteArrayInputStream(bytes(16)) }, 8))
    val copied     = observable.copy(bufferSize = 4)
    assertEquals(copied.bufferSize, 4)
    val first  = new CollectingObserver
    val second = new CollectingObserver
    copied.subscribe(first)
    first.subscription.request(10)
    copied.subscribe(second)
    second.subscription.request(10)
    assertEquals(opens, 2)
    assert(first.completed && second.completed)
    assertEquals(first.buffers.size, 4)
  }

  test("copy with another stream is a plain eager observable") {
    val observable = direct(GridFSStreamObservable(() => new ByteArrayInputStream(bytes(16)), 8))
    val copied     = observable.copy(inputStream = new ByteArrayInputStream(bytes(8)))
    val observer   = new CollectingObserver
    copied.subscribe(observer)
    observer.subscription.request(10)
    assertEquals(observer.buffers.size, 1)
  }

  test("cancel racing the open closes the stream at most once") {
    (1 to 3000).foreach {
      _ =>
        val closes = new java.util.concurrent.atomic.AtomicInteger(0)
        val opens  = new java.util.concurrent.atomic.AtomicInteger(0)
        val in     = new ByteArrayInputStream(bytes(16)) {
          override def close(): Unit = { closes.incrementAndGet(); super.close() }
        }
        val observable = direct(GridFSStreamObservable(() => { opens.incrementAndGet(); in }, 8))
        val observer   = new CollectingObserver
        observable.subscribe(observer)
        val start     = new java.util.concurrent.CountDownLatch(1)
        val requester = new Thread(
          () => { start.await(); observer.subscription.request(1) }
        )
        val canceller = new Thread(
          () => { start.await(); observer.subscription.unsubscribe() }
        )
        requester.start()
        canceller.start()
        start.countDown()
        requester.join()
        canceller.join()
        assertEquals(closes.get(), opens.get(), "every opened stream is closed exactly once")
    }
  }
}
