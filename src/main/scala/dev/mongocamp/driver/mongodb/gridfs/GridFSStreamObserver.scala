package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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
  private val streamClosed = new AtomicBoolean(false)
  // guards `writing`, the termination of the promise and resultLength, never held while the OutputStream is used
  private val state   = new Object
  private var writing = false

  /** Completed with the number of downloaded bytes on success, failed on any stream or write error and failed with a `CancellationException` after `cancel()`. */
  val done: Future[Long] = promise.future

  override def onSubscribe(s: Subscription): Unit = {
    subscription.set(s)
    if (promise.isCompleted) s.unsubscribe() else s.request(Long.MaxValue)
  }

  /**
    * Stops the download: no write starts after this method returned, the subscription is cancelled and the OutputStream is closed exactly once. A write that
    * is already running is not interrupted, the stream is then closed right after it (also when `cancel()` is called from inside that write). `done` fails
    * with a `CancellationException` and `resultLength` is -1, as after an error. Does not block on a running write.
    */
  def cancel(): Unit = {
    if (terminate(new CancellationException("The download was cancelled"))) Option(subscription.get()).foreach(_.unsubscribe())
  }

  // terminates the observer with a failure; the stream is closed here when no write is running, otherwise by the running write when it ends
  private def terminate(e: Throwable): Boolean = {
    val (won, closeNow) = state.synchronized {
      val won = promise.tryFailure(e)
      if (won) {
        resultLength.set(-1)
        completed.set(true)
      }
      (won, won && !writing)
    }
    if (won && !e.isInstanceOf[CancellationException]) logger.error(e.getMessage, e)
    if (closeNow) closeStream()
    won
  }

  private def closeStream(): Unit =
    if (streamClosed.compareAndSet(false, true)) {
      try outputStream.close()
      catch {
        case t: Throwable => logger.debug(t.getMessage, t)
      }
    }

  // false when the observer is already terminated, otherwise a write (or the final close) may start: terminate only marks it, the stream stays open
  private def begin(): Boolean = state.synchronized {
    if (promise.isCompleted) false
    else {
      writing = true
      true
    }
  }

  private def end(): Unit = {
    val closeNow = state.synchronized {
      writing = false
      promise.isCompleted && !streamClosed.get()
    }
    if (closeNow) closeStream()
  }

  override def onNext(buffer: ByteBuffer): Unit =
    if (begin()) {
      try {
        val bytes = new Array[Byte](buffer.remaining())
        buffer.get(bytes, 0, bytes.length)
        buffer.asInstanceOf[Buffer].clear()
        outputStream.write(bytes)
        state.synchronized {
          if (!promise.isCompleted) resultLength.addAndGet(bytes.length.toLong)
        }
      }
      catch {
        case t: Throwable => onError(t)
      }
      finally end()
    }

  override def onError(e: Throwable): Unit = terminate(e)

  override def onComplete(): Unit =
    if (begin()) {
      try {
        streamClosed.set(true)
        outputStream.close()
        state.synchronized {
          if (promise.trySuccess(resultLength.get())) completed.set(true)
        }
      }
      catch {
        case t: Throwable => onError(t)
      }
      finally end()
    }
}
