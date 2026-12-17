package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.runtime.AbstractFunction2
import scala.util.control.NonFatal

/** Publishes the content of an InputStream as ByteBuffers of at most `bufferSize` bytes (must be positive). The observable can be subscribed more than once: the
  * lazy variant opens a fresh stream for every subscription, the eager variant (stream passed by the caller) signals onError to a second subscriber because the
  * stream cannot be read twice. The stream is closed once when the subscription completes, fails or is cancelled.
  */
case class GridFSStreamObservable(inputStream: InputStream, bufferSize: Int = 1024 * 64) extends Observable[ByteBuffer] with LazyLogging {
  require(bufferSize > 0, "bufferSize must be positive, was " + bufferSize)

  /** true while at least one subscription of this observable is active (subscribed and not yet completed, failed or cancelled). It is false again after completion, so do not use it as a completed flag. */
  val isPublishing = new AtomicBoolean(false)
  private val activeSubscriptions = new AtomicInteger(0)

  // counter and flag change together, so isPublishing never reflects an outdated count
  private val countLock = new Object

  private def adjustSubscriptions(delta: Int): Unit = countLock.synchronized {
    isPublishing.set(activeSubscriptions.addAndGet(delta) > 0)
  }

  /**
    * Same as the generated copy, but a lazy observable stays lazy: when the stream is not replaced, the copy opens its own stream per subscription as well.
    * The copy of an eager observable with the same stream shares that one stream with the original, so only one of them can consume it.
    */
  def copy(inputStream: InputStream = this.inputStream, bufferSize: Int = this.bufferSize): GridFSStreamObservable = {
    val copied = new GridFSStreamObservable(inputStream, bufferSize)
    if (inputStream eq this.inputStream) copied.openStream = openStream
    copied
  }

  @deprecated("no longer used, every emission gets its own buffer", "4.0.0")
  lazy val buffer: Array[Byte] = new Array[Byte](bufferSize)

  // set by the lazy factory: every subscription then opens its own stream
  @volatile private[gridfs] var openStream: Option[() => InputStream] = None
  // the eager variant wraps one single stream, which only one subscription can consume
  private val eagerClaimed = new AtomicBoolean(false)

  override def subscribe(subscriber: Observer[_ >: ByteBuffer]): Unit = {
    val subscription = GridFSSubscription(subscriber)
    if (openStream.isEmpty && !eagerClaimed.compareAndSet(false, true)) {
      subscription.reject(new IllegalStateException("The input stream of this GridFSStreamObservable is already consumed, create a new observable for every upload"))
    }
    else {
      adjustSubscriptions(1)
      try subscriber.onSubscribe(subscription)
      catch {
        case NonFatal(t) =>
          // a subscriber must not throw (reactive streams 2.13): the subscription is cancelled and the failure is logged
          logger.error("subscriber failed in onSubscribe: " + t.getMessage, t)
          subscription.unsubscribe()
      }
    }
  }

  case class GridFSSubscription(subscriber: Observer[_ >: ByteBuffer]) extends Subscription {
    private val terminated                  = new AtomicBoolean(false)
    private val streamClosed                = new AtomicBoolean(false)
    private val demand                      = new AtomicLong(0)
    private val wip                         = new AtomicInteger(0)
    private val pendingError                = new AtomicReference[Throwable](null)
    // the eager stream is owned by the subscription from the start, so cancelling before the first request closes it
    @volatile private var opened: Option[InputStream] = if (openStream.isEmpty) Some(inputStream) else None

    private def source: InputStream = opened.getOrElse {
      val stream = openStream.map(open => open()).getOrElse(inputStream)
      opened = Some(stream)
      // cancelled while the stream was being opened: nobody else will close it
      if (terminated.get()) closeOnce()
      stream
    }

    // terminate and a concurrent open both may try to close: the stream is closed by the first one only
    private def closeOnce(): Unit =
      opened.foreach {
        stream =>
          if (streamClosed.compareAndSet(false, true)) {
            try stream.close()
            catch {
              case e: Exception => logger.warn(e.getMessage, e)
            }
          }
      }

    // true for the one call that terminates the subscription: the stream is closed exactly once
    private def terminate(closeStream: Boolean): Boolean =
      if (terminated.compareAndSet(false, true)) {
        adjustSubscriptions(-1)
        if (closeStream) closeOnce()
        true
      }
      else false

    // the stream belongs to an earlier subscription: signal the error without touching it
    private[gridfs] def reject(t: Throwable): Unit = {
      terminated.set(true)
      subscriber.onSubscribe(this)
      subscriber.onError(t)
    }

    private def fail(t: Throwable): Unit =
      if (terminate(closeStream = true)) {
        logger.error(t.getMessage, t)
        subscriber.onError(t)
      }

    private def complete(): Unit =
      if (terminate(closeStream = true)) {
        try subscriber.onComplete()
        catch {
          // onError must not follow onComplete
          case NonFatal(t) => logger.error("subscriber failed in onComplete: " + t.getMessage, t)
        }
      }

    override def request(n: Long): Unit =
      if (n <= 0) {
        // delivered by the drain loop so that signals stay serialized
        pendingError.compareAndSet(null, new IllegalArgumentException("3.9 Rule violation: request must be positive, was " + n))
        drain()
      }
      else {
        demand.getAndUpdate(current => if (Long.MaxValue - current < n) Long.MaxValue else current + n)
        drain()
      }

    private def drain(): Unit =
      if (wip.getAndIncrement() == 0) {
        var missed = 1
        while (missed != 0) {
          while (!terminated.get() && (pendingError.get() != null || demand.get() > 0)) {
            val error = pendingError.getAndSet(null)
            if (error != null) fail(error) else emitNext()
          }
          missed = wip.addAndGet(-missed)
        }
      }

    private def emitNext(): Unit =
      try {
        // a fresh array per emission: consumers may process the buffer asynchronously
        val chunk = new Array[Byte](bufferSize)
        val len   = source.read(chunk)
        if (len < 0) complete()
        else if (!terminated.get()) {
          demand.getAndUpdate(current => if (current == Long.MaxValue) current else current - 1)
          subscriber.onNext(ByteBuffer.wrap(chunk, 0, len))
        }
      }
      catch {
        case e: InterruptedException =>
          Thread.currentThread.interrupt()
          fail(e)
        case NonFatal(t) =>
          fail(t)
      }

    override def unsubscribe(): Unit = terminate(closeStream = true)

    override def isUnsubscribed: Boolean = terminated.get()
  }
}

object GridFSStreamObservable extends AbstractFunction2[InputStream, Int, GridFSStreamObservable] {

  /** Creates an observable that opens its stream not before the first request of a subscription, so an unused or immediately cancelled observable never holds a file handle. Every subscription opens its own stream. */
  def apply(open: () => InputStream, bufferSize: Int): GridFSStreamObservable = {
    val observable = new GridFSStreamObservable(new LazyInputStream(open), bufferSize)
    observable.openStream = Some(open)
    observable
  }

  private class LazyInputStream(open: () => InputStream) extends InputStream {
    private var underlying: Option[InputStream] = None
    private var closed                          = false

    private def stream: InputStream = synchronized {
      if (closed) throw new java.io.IOException("Stream closed")
      underlying match {
        case Some(s) => s
        case None =>
          val s = open()
          underlying = Some(s)
          s
      }
    }

    override def read(): Int = stream.read()

    override def read(b: Array[Byte], off: Int, len: Int): Int = stream.read(b, off, len)

    override def available(): Int = stream.available()

    override def close(): Unit = synchronized {
      closed = true
      underlying.foreach(_.close())
    }
  }
}
