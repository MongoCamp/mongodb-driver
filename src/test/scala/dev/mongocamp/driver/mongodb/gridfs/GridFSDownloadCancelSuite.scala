package dev.mongocamp.driver.mongodb.gridfs

import dev.mongocamp.driver.mongodb.test.TestDatabase.provider
import dev.mongocamp.driver.mongodb.GridFSDAO
import dev.mongocamp.driver.MongoImplicits
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeoutException
import scala.concurrent.duration._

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
}
