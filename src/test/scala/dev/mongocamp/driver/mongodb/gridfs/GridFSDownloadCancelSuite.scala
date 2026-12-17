package dev.mongocamp.driver.mongodb.gridfs

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.{ Logger => LogbackLogger }
import dev.mongocamp.driver.mongodb.operation.ObservableIncludes.DefaultMaxWaitDuration
import dev.mongocamp.driver.mongodb.test.TestDatabase.provider
import dev.mongocamp.driver.mongodb.GridFSDAO
import dev.mongocamp.driver.MongoImplicits
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.slf4j.LoggerFactory
import scala.concurrent.duration._
import scala.concurrent.Future
import scala.concurrent.Promise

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

  private val scheduler = Executors.newSingleThreadScheduledExecutor()

  override def afterAll(): Unit = {
    scheduler.shutdownNow()
    super.afterAll()
  }

  // observer whose completion arrives after the given delay (no thread is blocked), the stream records whether it was closed
  private def delayedObserver(delay: Duration, closed: AtomicBoolean = new AtomicBoolean(false)): GridFSStreamObserver = {
    val out = new OutputStream {
      def write(b: Int): Unit = ()
      override def close(): Unit = closed.set(true)
    }
    new GridFSStreamObserver(out) {
      override val done: Future[Long] = {
        val promise = Promise[Long]()
        scheduler.schedule(new Runnable { def run(): Unit = promise.trySuccess(42L) }, delay.toMillis, TimeUnit.MILLISECONDS)
        promise.future
      }
    }
  }

  // the actual behaviour test of this suite: fails with a TimeoutException on the 10s default
  test("default download overload waits without limit") {
    val delay = DefaultMaxWaitDuration + 1.second
    assert(delay < munitTimeout, s"the stub delay $delay must stay below the suite timeout $munitTimeout")
    val observer = delayedObserver(delay)
    assertEquals(CancelFilesDAO.streamObserverResult(observer), 42L)
  }

  // characterization
  test("explicit maxWait still times out and cancels the download") {
    val closed   = new AtomicBoolean(false)
    val observer = delayedObserver(5.seconds, closed)
    intercept[TimeoutException](CancelFilesDAO.streamObserverResult(observer, 200.millis))
    assert(closed.get())
    assert(observer.completed.get())
  }

  // characterization
  test("a failed download still throws") {
    // the observer logs the error with a stack trace, silence it for this test
    val logger   = LoggerFactory.getLogger(classOf[GridFSStreamObserver]).asInstanceOf[LogbackLogger]
    val previous = logger.getLevel
    logger.setLevel(Level.OFF)
    try {
      val observer = GridFSStreamObserver(new java.io.ByteArrayOutputStream())
      observer.onError(new IllegalStateException("boom"))
      intercept[IllegalStateException](CancelFilesDAO.streamObserverResult(observer))
    }
    finally logger.setLevel(previous)
  }

  test("the default wait of the download overloads is unlimited") {
    assertEquals(Base.DownloadDefaultMaxWait, Duration.Inf)
  }
}
