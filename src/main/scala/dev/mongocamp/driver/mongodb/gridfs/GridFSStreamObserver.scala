package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.mongodb.scala.Observer
import scala.concurrent.Future
import scala.concurrent.Promise

case class GridFSStreamObserver(outputStream: OutputStream) extends Observer[ByteBuffer] with LazyLogging {
  val completed    = new AtomicBoolean(false)
  val resultLength = new AtomicLong(0)

  private val promise = Promise[Long]()

  /** Completed with the number of downloaded bytes on success, failed on any stream or write error. */
  val done: Future[Long] = promise.future

  override def onNext(buffer: ByteBuffer): Unit = {
    if (!promise.isCompleted) {
      try {
        val bytes = new Array[Byte](buffer.remaining())
        buffer.get(bytes, 0, bytes.length)
        buffer.asInstanceOf[Buffer].clear()
        outputStream.write(bytes)
        resultLength.addAndGet(bytes.length.toLong)
      }
      catch {
        case t: Throwable => onError(t)
      }
    }
  }

  override def onError(e: Throwable): Unit = {
    logger.error(e.getMessage, e)
    try outputStream.close()
    catch {
      case t: Throwable => logger.debug(t.getMessage, t)
    }
    resultLength.set(-1)
    completed.set(true)
    promise.tryFailure(e)
  }

  override def onComplete(): Unit = {
    if (!promise.isCompleted) {
      try {
        outputStream.close()
        completed.set(true)
        promise.trySuccess(resultLength.get())
      }
      catch {
        case t: Throwable => onError(t)
      }
    }
  }
}
