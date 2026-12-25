package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.nio.ByteBuffer
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.util.control.NonFatal
import scala.util.Failure
import scala.util.Success
import scala.util.Try

/** Reads a source of buffers of any size as chunks of exactly `chunkSizeBytes` (only the last one may be shorter). The source is only asked for data while a
  * call of `nextChunk` waits for it, and for one buffer at a time.
  */
private[gridfs] class GridFSChunkReader(source: Observable[ByteBuffer], chunkSizeBytes: Int) extends Observer[ByteBuffer] with LazyLogging {

  // guards all fields below, never held while the source is called or a promise is completed
  private val lock                                  = new Object
  private var subscription: Subscription            = null
  private var waiting: Promise[Option[Array[Byte]]] = null
  // a buffer is requested and not yet delivered
  private var requested = false
  // the rest of a buffer that is larger than the chunk it was read for
  private var buffer: ByteBuffer = null
  private var chunk: Array[Byte] = null
  private var filled             = 0
  private var finished           = false
  private var failure: Throwable = null

  /** Subscribes to the source, without requesting data. */
  def start(): Unit =
    try source.subscribe(this)
    catch {
      case NonFatal(t) => fail(t)
    }

  /** The next chunk, None at the end of the source. Must not be called again before the previous call has finished. */
  def nextChunk(): Future[Option[Array[Byte]]] = {
    val promise = Promise[Option[Array[Byte]]]()
    lock.synchronized {
      waiting = promise
    }
    advance()
    promise.future
  }

  /** Stops reading and cancels the source, a waiting `nextChunk` and all later calls fail with the error. */
  def cancel(t: Throwable): Unit = fail(t)

  override def onSubscribe(s: Subscription): Unit = {
    val accepted = lock.synchronized {
      val accepted = subscription == null && failure == null
      if (accepted) subscription = s
      accepted
    }
    if (accepted) advance() else unsubscribe(s)
  }

  override def onNext(value: ByteBuffer): Unit = {
    if (value == null) {
      val npe = new NullPointerException("onNext(null)")
      fail(npe)
      throw npe
    }
    val expected = lock.synchronized {
      val expected = requested
      if (expected) {
        requested = false
        // the position of the buffer of the caller stays untouched
        buffer = value.duplicate()
      }
      expected
    }
    if (expected) advance() else fail(new IllegalStateException("The source delivered more buffers than requested"))
  }

  override def onError(e: Throwable): Unit = {
    lock.synchronized {
      if (!finished && failure == null) failure = if (e == null) new NullPointerException("onError(null)") else e
      finished = true
    }
    advance()
  }

  override def onComplete(): Unit = {
    lock.synchronized {
      finished = true
    }
    advance()
  }

  private def fail(t: Throwable): Unit = {
    val active = lock.synchronized {
      if (failure == null) failure = t
      val active = if (finished) null else subscription
      finished = true
      buffer = null
      chunk = null
      filled = 0
      active
    }
    if (active != null) unsubscribe(active)
    advance()
  }

  private def unsubscribe(s: Subscription): Unit =
    try s.unsubscribe()
    catch {
      case NonFatal(t) => logger.debug(t.getMessage, t)
    }

  // answers the waiting call or requests the next buffer for it
  private def advance(): Unit = {
    var answer: Option[(Promise[Option[Array[Byte]]], Try[Option[Array[Byte]]])] = None
    var request: Subscription                                                    = null
    lock.synchronized {
      if (waiting != null) {
        val result =
          try nextResult()
          catch {
            // also a fatal error (e.g. no memory for the chunk): the upload must not wait forever
            case t: Throwable => Some(Failure(t))
          }
        result.foreach {
          value =>
            answer = Some((waiting, value))
            waiting = null
        }
        if (result.isEmpty && subscription != null && !requested) {
          requested = true
          request = subscription
        }
      }
    }
    answer.foreach {
      case (promise, value) => promise.tryComplete(value)
    }
    if (request != null) {
      try request.request(1)
      catch {
        case NonFatal(t) => fail(t)
      }
    }
  }

  private def nextResult(): Option[Try[Option[Array[Byte]]]] =
    if (failure != null) Some(Failure(failure))
    else {
      fill()
      if (filled == chunkSizeBytes) Some(Success(Some(takeChunk())))
      else if (finished) Some(Success(if (filled == 0) None else Some(takeChunk())))
      else None
    }

  private def takeChunk(): Array[Byte] = {
    val result = if (filled == chunkSizeBytes) chunk else java.util.Arrays.copyOf(chunk, filled)
    chunk = null
    filled = 0
    result
  }

  private def fill(): Unit =
    if (buffer != null) {
      if (buffer.hasRemaining) {
        if (chunk == null) chunk = new Array[Byte](chunkSizeBytes)
        val length = math.min(buffer.remaining(), chunkSizeBytes - filled)
        buffer.get(chunk, filled, length)
        filled += length
      }
      if (!buffer.hasRemaining) buffer = null
    }
}
