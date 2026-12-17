package dev.mongocamp.driver.mongodb.gridfs

import dev.mongocamp.driver.mongodb.test.TestDatabase.provider
import dev.mongocamp.driver.mongodb.GridFSDAO
import dev.mongocamp.driver.MongoImplicits
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeoutException
import dev.mongocamp.driver.mongodb.operation.ObservableIncludes.DefaultMaxWaitDuration
import scala.concurrent.duration._
import scala.concurrent.Future
import scala.concurrent.ExecutionContext.Implicits.global

class GridFSDownloadCancelSuite extends munit.FunSuite with MongoImplicits {

  override def munitTimeout: Duration = 60.seconds

  object CancelFilesDAO extends GridFSDAO(provider, "download_cancel_test")

  test("a download that timed out stops writing into the OutputStream") {
    val content = new Array[Byte](512 * 1024)
    val oid     = CancelFilesDAO.insertOne("big.bin", new ByteArrayInputStream(content), chunkSizeBytes = 1024).result()
    try {
      val writes = new AtomicInteger(0)
      val closed = new AtomicBoolean(false)
      val slow = new OutputStream {
        def write(b: Int): Unit = {
          writes.incrementAndGet()
          Thread.sleep(50)
        }
        override def write(b: Array[Byte]): Unit = write(0)
        override def close(): Unit = closed.set(true)
      }
      intercept[TimeoutException](CancelFilesDAO.downloadStreamResult(oid, slow, 300.millis))
      Thread.sleep(200)
      val afterTimeout = writes.get()
      Thread.sleep(500)
      assertEquals(writes.get(), afterTimeout)
      assert(closed.get())
    }
    finally CancelFilesDAO.drop().result(60)
  }

  test("an interrupted wait cancels the download and keeps the interrupt flag") {
    val observer = GridFSStreamObserver(new java.io.ByteArrayOutputStream())
    var thrown: Option[Throwable] = None
    @volatile var flag            = false
    val waiter = new Thread(() => {
      try CancelFilesDAO.streamObserverResult(observer, 30.seconds)
      catch { case t: Throwable => thrown = Some(t) }
      flag = Thread.currentThread.isInterrupted
    })
    waiter.start()
    Thread.sleep(200)
    waiter.interrupt()
    waiter.join(5000)
    assert(thrown.exists(_.isInstanceOf[InterruptedException]))
    assert(flag)
    assert(observer.done.isCompleted)
  }

  // observer whose completion arrives after the given delay, the stream records whether it was closed
  private def delayedObserver(delay: Duration, closed: AtomicBoolean = new AtomicBoolean(false)): GridFSStreamObserver = {
    val out = new OutputStream {
      def write(b: Int): Unit = ()
      override def close(): Unit = closed.set(true)
    }
    new GridFSStreamObserver(out) {
      override val done: Future[Long] = Future { Thread.sleep(delay.toMillis); 42L }
    }
  }

  test("default download overload waits without limit") {
    val observer = delayedObserver(DefaultMaxWaitDuration + 1.second)
    assertEquals(CancelFilesDAO.streamObserverResult(observer), 42L)
  }

  test("explicit maxWait still times out and cancels the download") {
    val closed   = new AtomicBoolean(false)
    val observer = delayedObserver(5.seconds, closed)
    intercept[TimeoutException](CancelFilesDAO.streamObserverResult(observer, 200.millis))
    assert(closed.get())
    assert(observer.completed.get())
  }

  test("a failed download still throws") {
    val observer = GridFSStreamObserver(new java.io.ByteArrayOutputStream())
    observer.onError(new IllegalStateException("boom"))
    intercept[IllegalStateException](CancelFilesDAO.streamObserverResult(observer))
  }

  test("the default wait of the download overloads is unlimited") {
    assertEquals(Base.DownloadDefaultMaxWait, Duration.Inf)
  }
}
