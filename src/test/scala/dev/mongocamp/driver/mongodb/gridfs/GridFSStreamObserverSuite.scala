package dev.mongocamp.driver.mongodb.gridfs

import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import scala.concurrent.duration._
import scala.concurrent.Await

class GridFSStreamObserverSuite extends munit.FunSuite {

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

  test("cancel during a write neither blocks nor closes the stream while the write runs, and closes it once") {
    val out      = new BlockingOutputStream
    val observer = GridFSStreamObserver(out)
    val writer   = new Thread(() => observer.onNext(ByteBuffer.wrap(Array[Byte](1))))
    writer.start()
    assert(out.inWrite.await(5, TimeUnit.SECONDS))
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
    val closes = new AtomicInteger(0)
    val inWrite = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val out = new OutputStream {
      def write(b: Int): Unit = {
        inWrite.countDown()
        release.await(5, TimeUnit.SECONDS)
        throw new java.io.IOException("late failure")
      }
      override def close(): Unit = closes.incrementAndGet()
    }
    val observer = GridFSStreamObserver(out)
    val writer   = new Thread(() => observer.onNext(ByteBuffer.wrap(Array[Byte](1))))
    writer.start()
    assert(inWrite.await(5, TimeUnit.SECONDS))
    observer.cancel()
    release.countDown()
    writer.join(5000)
    assertEquals(closes.get(), 1)
    intercept[CancellationException](Await.result(observer.done, 1.second))
  }

  test("onNext after cancel writes nothing") {
    val out      = new BlockingOutputStream
    val observer = GridFSStreamObserver(out)
    observer.cancel()
    observer.onNext(ByteBuffer.wrap(Array[Byte](1)))
    assertEquals(out.writes.get(), 0)
    assertEquals(out.closes.get(), 1)
  }
}
