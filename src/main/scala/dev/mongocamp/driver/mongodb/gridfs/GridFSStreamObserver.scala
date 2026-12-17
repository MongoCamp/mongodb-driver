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
  // guards `writing`, `terminated` and resultLength, never held while the OutputStream is used
  private val state   = new Object
  private var writing = false
  @volatile private var terminated = false

  /** Completed with the number of downloaded bytes on success, failed on any stream or write error and failed with a `CancellationException` after `cancel()`. */
  val done: Future[Long] = promise.future

  override def onSubscribe(s: Subscription): Unit = {
    subscription.set(s)
    if (terminated) unsubscribeGuarded(s) else s.request(Long.MaxValue)
  }

  /**
    * Stops the download: no write is admitted after this method returned (a write admitted just before may still start, it never overlaps the close), the subscription is cancelled and the OutputStream is closed exactly once. A write that
    * is already running is not interrupted, the stream is then closed right after it (also when `cancel()` is called from inside that write). `done` fails
    * with a `CancellationException` and `resultLength` is -1, as after an error. Does not block on a running write.
    */
  def cancel(): Unit = {
    terminateAndUnsubscribe(new CancellationException("The download was cancelled"), writerDone = false)
  }

  // terminates and, only for the winning call, cancels the subscription; an unsubscribe failure never escapes (as for closeStream)
  private def terminateAndUnsubscribe(e: Throwable, writerDone: Boolean): Unit =
    if (terminate(e, writerDone)) Option(subscription.get()).foreach(unsubscribeGuarded)

  private def unsubscribeGuarded(s: Subscription): Unit =
    try s.unsubscribe()
    catch {
      case t: Throwable => logger.debug(t.getMessage, t)
    }

  // terminates the observer with a failure; the stream is closed here when no write is running, otherwise by the running write when it ends
  // writerDone: the calling thread is the writer and its write has ended, so the stream is closed here as well
  private def terminate(e: Throwable, writerDone: Boolean = false): Boolean = {
    val (won, closeNow) = state.synchronized {
      val won = !terminated
      if (won) {
        terminated = true
        resultLength.set(-1)
        completed.set(true)
        if (writerDone) writing = false
      }
      (won, won && !writing)
    }
    // the stream is closed (outside the lock) before done is completed, so a waiter never sees an open stream; with a running write the writer closes it after the write
    if (closeNow) closeStream()
    // completed after the lock is released and after the values are set, so waiters and synchronous callbacks see the final state
    if (won) promise.tryFailure(e)
    if (won && !e.isInstanceOf[CancellationException]) logger.error(e.getMessage, e)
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
    if (terminated) false
    else {
      writing = true
      true
    }
  }

  private def end(): Unit = {
    val closeNow = state.synchronized {
      writing = false
      terminated && !streamClosed.get()
    }
    if (closeNow) closeStream()
  }

  /** Test hook, called right after the write and before the write ends. */
  private[gridfs] def afterWrite(): Unit = ()

  /** Must not be called concurrently (Reactive Streams 1.3), a concurrent call can interleave its writes. */
  override def onNext(buffer: ByteBuffer): Unit =
    if (begin()) {
      try {
        val bytes = new Array[Byte](buffer.remaining())
        buffer.get(bytes, 0, bytes.length)
        buffer.asInstanceOf[Buffer].clear()
        outputStream.write(bytes)
        afterWrite()
        state.synchronized {
          if (!terminated) resultLength.addAndGet(bytes.length.toLong)
        }
      }
      catch {
        // a write error ends the download: stop the driver from streaming further chunks that would be discarded
        case t: Throwable => terminateAndUnsubscribe(t, writerDone = true)
      }
      finally end()
    }

  override def onError(e: Throwable): Unit = terminate(e)

  override def onComplete(): Unit =
    if (begin()) {
      try {
        streamClosed.set(true)
        outputStream.close()
        val length = state.synchronized {
          if (terminated) None
          else {
            terminated = true
            completed.set(true)
            Some(resultLength.get())
          }
        }
        length.foreach(promise.trySuccess)
      }
      catch {
        case t: Throwable => onError(t)
      }
      finally end()
    }
}
