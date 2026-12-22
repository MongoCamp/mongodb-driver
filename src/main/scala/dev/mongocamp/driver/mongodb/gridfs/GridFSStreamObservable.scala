package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.util.control.NonFatal

/** Publishes the content of an InputStream as ByteBuffers of at most `bufferSize` bytes (must be positive). The observable can be subscribed more than once:
  * the lazy variant opens a fresh stream for every subscription, the eager variant (stream passed by the caller) signals onError to a second subscriber because
  * the stream cannot be read twice. The stream is closed once when the subscription completes, fails or is cancelled (a cancel closes it on a pool thread).
  *
  * The stream is read and the subscriber is signalled (`onNext`, `onComplete`, `onError`) on a thread of the shared I/O pool (`mongocamp-gridfs-io-N`), not on
  * the thread that calls `request(n)`: `request` only records the demand and returns. Signals are serialized, so the subscriber never sees two of them at the
  * same time, and none of them starts before `onSubscribe` has returned. Consequently `isPublishing` and the closing of the stream change asynchronously after
  * a `request`. A NonFatal exception thrown by `onNext` is signalled as onError, as before. A fatal error (e.g. a `LinkageError`) thrown by `onNext` or
  * `onComplete` closes the stream and ends on the pool thread (its uncaught exception handler); it does not reach the caller of `request` and is not signalled
  * as onError. An error while reading (also a fatal one) is signalled as onError. onError runs on the pool thread, except for the second subscriber of the
  * eager variant (synchronously in `subscribe`) and a rejected execution (on the thread of `request` or `subscribe`, after `onSubscribe` has returned). A fatal
  * error thrown by `onSubscribe` cancels the subscription and is rethrown to the caller of `subscribe`. Thread locals, MDC and the context class loader of the
  * caller are not transferred to the pool thread, which matters for the InputStream and for a lazy `open()`.
  *
  * A cancel (`unsubscribe()`) closes the stream at once as a task of its own on the I/O pool, never on the calling (driver) thread, because closing can block
  * (e.g. an HTTP response stream drains its body). It also happens while a read is blocked: closing is the way to release a blocked read of a socket or pipe.
  * If the pool rejects the task, the stream is closed on the calling thread. The interrupted read fails with an IOException, which is swallowed (no onNext, no
  * onError after a cancel). On a read error the stream is closed before onError is signalled, as it is before onComplete.
  *
  * A plain class with identity `equals` and `hashCode` (no `copy` of the case class generated, no `unapply`); the companion `apply` creates instances.
  *
  * Subscription states (`wip` is the drain token count, `terminated` is set by CAS so the stream is closed exactly once):
  * {{{
  *  subscribe ── eager stream already claimed ──► REJECTED (onSubscribe, then onError; stream untouched)
  *  subscribe ──► SUBSCRIBING (wip=1: token held, active subscriptions+1, onSubscribe runs)
  *     │  request(n) meanwhile: demand+=n (capped), wip++ (no drain yet)
  *     │  onSubscribe throws NonFatal ──► logged, unsubscribe ──► CANCELLED (release() still runs, the drain does nothing)
  *     │  onSubscribe throws fatal ──► unsubscribe ──► CANCELLED, rethrown to the caller (no release)
  *     ▼  release(): wip 1->0, or start a drain when requests arrived meanwhile
  *        (SUBSCRIBING or IDLE: the executor rejects the drain task ──► fail ──► FAILED)
  *  IDLE (wip=0) ── request(n>0): demand+=n / request(n<=0): pendingError ──► DRAINING
  *  DRAINING (one task on the executor; further requests only raise wip)
  *     ├─ pendingError ──► fail ──► FAILED
  *     ├─ demand>0: read a chunk ──► onNext, demand-- ──► loop
  *     │     read returns -1 ──► complete ──► COMPLETED
  *     │     read fails NonFatal / InterruptedException ──► fail ──► FAILED
  *     │     read fails fatal ──► fail (onError is signalled), then rethrown to the pool thread
  *     │     onNext throws NonFatal / InterruptedException ──► fail ──► FAILED
  *     │     onNext or onComplete throws fatal ──► terminate(close), rethrown to the pool thread (no onError);
  *     │     a fatal error of onError in fail takes the same way
  *     └─ demand==0 and no missed requests ──► IDLE
  *  any state ── unsubscribe() ──► CANCELLED: terminated; the stream is closed as a task on the executor
  *                                 (inline when rejected), only if it was opened;
  *                                 a blocked read fails with an IOException, which is swallowed
  *  COMPLETED / FAILED: terminal; terminate() closes the stream. CANCELLED: terminal, closed by the executor task above.
  *  Every terminal state decrements the active subscriptions (isPublishing) once.
  * }}}
  */
class GridFSStreamObservable(val inputStream: InputStream, val bufferSize: Int = 1024 * 64) extends Observable[ByteBuffer] with LazyLogging {
  require(bufferSize > 0, "bufferSize must be positive, was " + bufferSize)

  /** true while at least one subscription of this observable is active (subscribed and not yet completed, failed or cancelled). It is false again after
    * completion, so do not use it as a completed flag.
    */
  val isPublishing                = new AtomicBoolean(false)
  private val activeSubscriptions = new AtomicInteger(0)

  // counter and flag change together, so isPublishing never reflects an outdated count
  private val countLock = new Object

  private def adjustSubscriptions(delta: Int): Unit = countLock.synchronized {
    isPublishing.set(activeSubscriptions.addAndGet(delta) > 0)
  }

  /** Same as the generated copy, but a lazy observable stays lazy: when the stream is not replaced, the copy opens its own stream per subscription as well. The
    * copy of an eager observable with the same stream shares that one stream with the original, so only one of them can consume it.
    */
  def copy(inputStream: InputStream = this.inputStream, bufferSize: Int = this.bufferSize): GridFSStreamObservable = {
    val copied = new GridFSStreamObservable(inputStream, bufferSize)
    if (inputStream eq this.inputStream) copied.openStream = openStream
    copied.executor = executor
    copied
  }

  @deprecated("no longer used, every emission gets its own buffer", "4.0.0")
  lazy val buffer: Array[Byte] = new Array[Byte](bufferSize)

  // set by the lazy factory: every subscription then opens its own stream
  @volatile private[gridfs] var openStream: Option[() => InputStream] = None
  // the eager variant wraps one single stream, which only one subscription can consume
  private val eagerClaimed = new AtomicBoolean(false)
  // runs the drain of a request on the shared I/O pool; tests replace it, a direct executor drains on the calling thread
  @volatile private[gridfs] var executor: Executor = GridFSIo.Executor

  override def subscribe(subscriber: Observer[? >: ByteBuffer]): Unit = {
    val subscription = GridFSSubscription(subscriber)
    if (openStream.isEmpty && !eagerClaimed.compareAndSet(false, true)) {
      subscription.reject(
        new IllegalStateException("The input stream of this GridFSStreamObservable is already consumed, create a new observable for every upload")
      )
    }
    else {
      adjustSubscriptions(1)
      try subscriber.onSubscribe(subscription)
      catch {
        case NonFatal(t) =>
          // a subscriber must not throw (reactive streams 2.13): the subscription is cancelled and the failure is logged
          logger.error("subscriber failed in onSubscribe: " + t.getMessage, t)
          subscription.unsubscribe()
        case t: Throwable =>
          // a fatal error is not swallowed, but the subscription is ended first so that isPublishing and the stream are cleaned up; no release(), nothing may signal afterwards
          subscription.unsubscribe()
          throw t
      }
      // signals may start only now (reactive streams 1.3)
      subscription.release()
    }
  }

  case class GridFSSubscription(subscriber: Observer[? >: ByteBuffer]) extends Subscription {
    private val terminated   = new AtomicBoolean(false)
    private val streamClosed = new AtomicBoolean(false)
    private val demand       = new AtomicLong(0)
    // starts with one token that is held until onSubscribe has returned, so no signal can overtake it
    private val wip          = new AtomicInteger(1)
    private val pendingError = new AtomicReference[Throwable](null)
    // the eager stream is owned by the subscription from the start, so cancelling before the first request closes it
    @volatile private var opened: Option[InputStream] = if (openStream.isEmpty) Some(inputStream) else None

    private def source: InputStream = opened.getOrElse {
      val stream = openStream
        .map(
          open => open()
        )
        .getOrElse(inputStream)
      opened = Some(stream)
      // cancelled while the stream was being opened: nobody else will close it
      if (terminated.get()) closeNow()
      stream
    }

    // terminate and a concurrent open both may try to close: the stream is closed by the first one only
    private def closeNow(): Unit =
      opened.foreach {
        stream =>
          if (streamClosed.compareAndSet(false, true)) {
            try stream.close()
            catch {
              case e: Exception => logger.debug(e.getMessage, e)
            }
          }
      }

    // true for the one call that terminates the subscription: the stream is closed exactly once
    private def terminate(closeStream: Boolean): Boolean =
      if (terminated.compareAndSet(false, true)) {
        adjustSubscriptions(-1)
        if (closeStream) closeNow()
        true
      }
      else false

    // the stream belongs to an earlier subscription: signal the error without touching it
    private[gridfs] def reject(t: Throwable): Unit = {
      terminated.set(true)
      // nothing to clean up here (no stream, not counted): a failing onSubscribe is only logged, the error is still signalled
      try subscriber.onSubscribe(this)
      catch {
        case NonFatal(e) => logger.error("subscriber failed in onSubscribe: " + e.getMessage, e)
      }
      subscriber.onError(t)
    }

    private def fail(t: Throwable): Unit =
      if (terminate(closeStream = true)) {
        logger.error(t.getMessage, t)
        try subscriber.onError(t)
        catch {
          case NonFatal(e) => logger.error("subscriber failed in onError: " + e.getMessage, e)
        }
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
        schedule()
      }
      else {
        demand.getAndUpdate(
          current => if (Long.MaxValue - current < n) Long.MaxValue else current + n
        )
        schedule()
      }

    // at most one drain task is scheduled: while one is queued or running, a request only raises wip and the running drain picks the new demand up
    private def schedule(): Unit =
      if (wip.getAndIncrement() == 0) startDrain()

    // gives up the token held during onSubscribe: a request that arrived meanwhile is drained now
    private[gridfs] def release(): Unit =
      if (!wip.compareAndSet(1, 0)) startDrain()

    private def startDrain(): Unit =
      try
        executor.execute(
          () => drain()
        )
      catch {
        case NonFatal(e) => fail(e)
      }

    private def drain(): Unit = {
      var missed = 1
      try {
        while (missed != 0) {
          while (!terminated.get() && (pendingError.get() != null || demand.get() > 0)) {
            val error = pendingError.getAndSet(null)
            if (error != null) fail(error) else emitNext()
          }
          missed = wip.addAndGet(-missed)
        }
      }
      catch {
        // emitNext already turned everything thrown by read or the subscriber into onError, so only failures of the signalling itself arrive here (e.g. the
        // logger in fail): a NonFatal one is routed to fail (a no-op when the subscription has terminated already)
        case NonFatal(t) => fail(t)
        // everything else (fatal errors, also ControlThrowable, e.g. a LinkageError thrown by the subscriber) is no reactive streams signal: the stream is closed,
        // no onError follows and the error reaches the uncaught exception handler of the pool thread
        case t: Throwable =>
          terminate(closeStream = true)
          throw t
      }
    }

    private def emitNext(): Unit = {
      // everything thrown while allocating, opening or reading is a publisher failure and ends in onError
      // a cancel closes the stream at once, also while this read is blocked: the read then fails with an IOException, which is ignored because the subscription
      // has terminated (fail is a no-op then). fail closes the stream before it signals onError.
      val read =
        if (terminated.get()) None
        else
          try {
            // a fresh array per emission: consumers may process the buffer asynchronously
            val chunk = new Array[Byte](bufferSize)
            Some((chunk, source.read(chunk)))
          }
          catch {
            case e: InterruptedException =>
              fail(e)
              Thread.currentThread.interrupt()
              None
            case NonFatal(t) =>
              fail(t)
              None
            case t: Throwable =>
              fail(t)
              throw t
          }
      read.foreach {
        case (chunk, len) =>
          if (len < 0) complete()
          else if (!terminated.get()) {
            demand.getAndUpdate(
              current => if (current == Long.MaxValue) current else current - 1
            )
            try subscriber.onNext(ByteBuffer.wrap(chunk, 0, len))
            catch {
              case e: InterruptedException =>
                fail(e)
                Thread.currentThread.interrupt()
              case NonFatal(t) =>
                fail(t)
            }
          }
      }
    }

    // a cancel must not block the calling (driver) thread: closing can be slow (e.g. an HTTP response stream drains its body), so it is a task of its own on the
    // I/O pool, which runs at once on the unbounded default pool and still unblocks a blocked read (the executor of the reads, so a direct executor closes inline). A rejected task closes on the calling thread.
    override def unsubscribe(): Unit =
      if (terminate(closeStream = false) && opened.isDefined) {
        try
          executor.execute(
            () => closeNow()
          )
        catch {
          case _: RejectedExecutionException => closeNow()
        }
      }

    override def isUnsubscribed: Boolean = terminated.get()
  }
}

object GridFSStreamObservable {

  /** Creates an observable for the stream (eager variant). */
  def apply(inputStream: InputStream, bufferSize: Int = 1024 * 64): GridFSStreamObservable = new GridFSStreamObservable(inputStream, bufferSize)

  /** Creates an observable that opens its stream not before the first request of a subscription, so an unused or immediately cancelled observable never holds a
    * file handle. Every subscription opens its own stream.
    */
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
        case None    =>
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
