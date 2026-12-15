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
    var subscription: Subscription = _

    override def onSubscribe(s: Subscription): Unit = subscription = s

    override def onNext(b: ByteBuffer): Unit = buffers += b

    override def onError(t: Throwable): Unit = error = Some(t)

    override def onComplete(): Unit = completed = true
  }

  private def bytes(n: Int): Array[Byte] = (0 until n).map(i => ('a' + (i / 8)).toByte).toArray

  test("stream is not opened before subscribe") {
    var opened = false
    val open: () => InputStream = () => {
      opened = true
      new ByteArrayInputStream(bytes(16))
    }
    val observable = GridFSStreamObservable(open, 8)
    assert(!opened)
    val observer = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    assert(opened)
  }

  test("unsubscribe closes the input stream") {
    val in         = new CloseTrackingInputStream(bytes(32))
    val observable = GridFSStreamObservable(() => in, 8)
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(1)
    observer.subscription.unsubscribe()
    assert(in.closed.get())
    assert(observer.subscription.isUnsubscribed)
  }

  test("unsubscribe before the first request does not open the stream") {
    var opened = false
    val observable = GridFSStreamObservable(() => { opened = true; new ByteArrayInputStream(bytes(8)) }, 8)
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.unsubscribe()
    assert(!opened)
  }

  test("request(3) emits three buffers") {
    val in         = new CloseTrackingInputStream(bytes(64))
    val observable = GridFSStreamObservable(() => in, 8)
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(3)
    assertEquals(observer.buffers.size, 3)
    assert(!observer.completed)
  }

  test("emitted buffers are independent copies") {
    val observable = GridFSStreamObservable(() => new ByteArrayInputStream(bytes(16)), 8)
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
    val observable = GridFSStreamObservable(() => in, 8)
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(10)
    assertEquals(observer.buffers.size, 2)
    assert(observer.completed)
    assert(in.closed.get())
  }

  test("existing constructor with an InputStream still works") {
    val in         = new CloseTrackingInputStream(bytes(16))
    val observable = GridFSStreamObservable(in, 8)
    val observer   = new CollectingObserver
    observable.subscribe(observer)
    observer.subscription.request(5)
    assertEquals(observer.buffers.size, 2)
    assert(observer.completed)
    assert(in.closed.get())
  }
}
