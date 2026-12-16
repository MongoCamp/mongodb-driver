package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.CancellationException
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.Future
import scala.concurrent.Promise

case class GridFSStreamObserver(outputStream: OutputStream) extends Observer[ByteBuffer] with LazyLogging {
  val completed    = new AtomicBoolean(false)
  val resultLength = new AtomicLong(0)

  private val promise      = Promise[Long]()
  private val subscription = new AtomicReference[Subscription](null)
  // a write runs under this lock, the stream is closed by the writer when a cancel arrives during a write
  private val writeLock    = new ReentrantLock()
  private val streamClosed = new AtomicBoolean(false)

  /** Completed with the number of downloaded bytes on success, failed on any stream or write error and failed with a `CancellationException` after `cancel()`. */
  val done: Future[Long] = promise.future

  override def onSubscribe(s: Subscription): Unit = {
    subscription.set(s)
    if (promise.isCompleted) s.unsubscribe() else s.request(Long.MaxValue)
  }

  /**
    * Stops the download: no write starts after this method returned, the subscription is cancelled and the OutputStream is closed exactly once. A write that
    * is already running is not interrupted, the stream is then closed right after it. `done` fails with a `CancellationException` and `resultLength` is -1, as
    * after an error. Does not block on a running write.
    */
  def cancel(): Unit =
    if (promise.tryFailure(new CancellationException("The download was cancelled"))) {
      resultLength.set(-1)
      completed.set(true)
      Option(subscription.get()).foreach(_.unsubscribe())
      if (writeLock.tryLock()) {
        try closeStream()
        finally writeLock.unlock()
      }
      // else: a write is running, it closes the stream when it is finished
    }

  private def closeStream(): Unit =
    if (streamClosed.compareAndSet(false, true)) {
      try outputStream.close()
      catch {
        case t: Throwable => logger.debug(t.getMessage, t)
      }
    }

  override def onNext(buffer: ByteBuffer): Unit = {
    writeLock.lock()
    try {
      if (!promise.isCompleted) {
        try {
          val bytes = new Array[Byte](buffer.remaining())
          buffer.get(bytes, 0, bytes.length)
          buffer.asInstanceOf[Buffer].clear()
          outputStream.write(bytes)
          if (!promise.isCompleted) resultLength.addAndGet(bytes.length.toLong)
        }
        catch {
          case t: Throwable => onError(t)
        }
      }
      // cancelled while writing: nobody else closes the stream
      if (promise.isCompleted) closeStream()
    }
    finally writeLock.unlock()
  }

  override def onError(e: Throwable): Unit =
    // after a cancel or an earlier error there is nothing to report
    if (promise.tryFailure(e)) {
      logger.error(e.getMessage, e)
      resultLength.set(-1)
      completed.set(true)
      writeLock.lock()
      try closeStream()
      finally writeLock.unlock()
    }

  override def onComplete(): Unit = {
    writeLock.lock()
    try {
      if (!promise.isCompleted) {
        try {
          streamClosed.set(true)
          outputStream.close()
          completed.set(true)
          promise.trySuccess(resultLength.get())
        }
        catch {
          case t: Throwable => onError(t)
        }
      }
    }
    finally writeLock.unlock()
  }
}
