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
import java.util.concurrent.Executor
import java.util.ArrayDeque
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.util.control.NonFatal

/** Writes a download to an OutputStream. The driver callbacks only hand the chunks over: every chunk is copied and written on a thread of the shared I/O pool
  * (`mongocamp-gridfs-io-N`), so a slow OutputStream never blocks the driver thread. The demand is one chunk at a time: 1 is requested in `onSubscribe` and the
  * next one only after the write of the previous chunk has finished. `onComplete` waits for the chunk in flight, the stream is closed after its write and
  * `done` succeeds afterwards. `cancel()` and errors never interrupt a running write, the stream is closed right after it, and `done` fails only after that
  * close (a waiter never sees an open stream or a write that is still running). The write error of the first failing write ends the download (`done` fails with
  * it, the subscription is cancelled). A chunk beyond the requested demand (also `onNext` without `onSubscribe`) ends the download with an
  * `IllegalStateException`, `onNext(null)` and `onError(null)` throw a `NullPointerException` and end it. A second subscription is cancelled. A fatal error
  * ends the download the same way, `done` then fails with an `ExecutionException` that boxes it (as for every Scala `Future`, also for an
  * `InterruptedException`), and it is rethrown after that: to the uncaught exception handler of the pool thread when it came from a write, otherwise to the
  * caller of the callback (the copy in `onNext`, the close in `onComplete` or the settling thread) or of `onSubscribe` (a failing `request`). Thread locals,
  * MDC and the context class loader of the driver thread are not transferred to the pool thread, which matters for the OutputStream.
  *
  * The OutputStream is closed on the I/O pool as well (also after `onComplete`, `onError` and `cancel()`), never on the driver thread, and only after the write
  * in flight has ended. `done` is completed after that close. Because the close may run on a pool thread, a fatal error of the close reaches the uncaught
  * exception handler of that thread. If the pool rejects the close task, the stream is closed on the calling thread.
  *
  * A plain class with identity `equals` and `hashCode` (no `copy`, no `unapply`); the companion `apply` creates instances.
  *
  * State machine. The fields marked in `state` are only changed under that lock; every close runs through `onIoThread`, and `done` is completed only after it.
  * {{{
  *   NEW ── onSubscribe(s) [first] ──► ACTIVE: request(1), outstanding=1, inFlight=0
  *    │       (already terminated: s is unsubscribed, nothing is requested)
  *    │  onSubscribe(s2) [second]: s2.unsubscribe, no state change
  *    │  onNext before onSubscribe: outstanding=0, so it is an overflow ───────────┐
  *    │                                                                            │
  *   ACTIVE ── onNext(chunk) [outstanding>0] ──► WRITING                           │
  *    │          (outstanding--, inFlight++, chunk copied, queued, executor        │
  *    │           runs one drain task that writes the queue one chunk at a time)   │
  *    │                                                                            │
  *    │  WRITING ── write ok, end() ──► requestNext ──► ACTIVE                     │
  *    │  WRITING ── onComplete ──► completePending=true (stays WRITING)            │
  *    │  WRITING ── last write ends and completePending ──► COMPLETING             │
  *    │                                                                            │
  *    ├── onComplete [inFlight==0] ──► COMPLETING (inFlight=1)                     │
  *    │     on the I/O thread: close the stream, terminated=true, completed=true,  │
  *    │     done.success(resultLength); then end() ─► settle (nothing to fail)     │
  *    │     ─► SETTLED(ok)                                                         │
  *    │     close throws ──► onError(t) ──► TERMINATED (fatal: rethrown after)     │
  *    │                                                                            ▼
  *    └── onError(e) / onNext(null) / cancel() / overflow / request fails /     TERMINATED
  *        write fails / copy fails / executor rejects ─────────────────────► (terminated=true,
  *        (all but onError also unsubscribe; a running write is never          resultLength=-1,
  *         interrupted)                                                        completed=true,
  *                                                                              failure=e)
  *   (a cancel() during COMPLETING while the close is still pending also ends here: done fails)
  *
  *   TERMINATED, inFlight>0:  wait; the write that ends calls end() or terminate(writerDone=true)
  *   TERMINATED, inFlight==0: settle(): settled=true, close the stream once on the I/O pool,
  *                            then done.failure(failure) ─► SETTLED(failed)
  *
  *   SETTLED: terminal. onNext is dropped (begin() is false), onComplete is ignored,
  *            onError and cancel lose the race (terminate returns false), settle is a no-op.
  * }}}
  */
class GridFSStreamObserver(val outputStream: OutputStream) extends Observer[ByteBuffer] with LazyLogging {
  val completed    = new AtomicBoolean(false)
  val resultLength = new AtomicLong(0)

  private val promise      = Promise[Long]()
  private val subscription = new AtomicReference[Subscription](null)
  private val streamClosed = new AtomicBoolean(false)
  // serializes request and unsubscribe (Reactive Streams 2.7), never taken while `state` is held. Only `request` waits for it, cancel() only tries it (see unsubscribeGuarded)
  private val subscriptionLock = new ReentrantLock()
  // a cancel that has not been performed yet: whoever holds the lock unsubscribes before it releases it, so a cancel is never lost
  private val cancelPending = new AtomicBoolean(false)
  // guarded by subscriptionLock
  @volatile private var unsubscribed = false
  // guards `inFlight`, `outstanding`, `terminated`, `completePending`, `draining`, `queue`, `failure`, `settled` and resultLength, never held while the OutputStream is used
  private val state = new Object
  // chunks admitted by onNext (queued or being written) plus the final close; the stream is only closed while it is 0
  private var inFlight = 0
  // chunks requested and not yet delivered; a chunk beyond that violates Reactive Streams 1.1
  private var outstanding     = 0
  private var completePending = false
  private var draining        = false
  private val queue           = new ArrayDeque[Array[Byte]]()
  // the error of the terminating call, `done` fails with it only after the stream is closed (see settle)
  private var failure: Throwable   = null
  private var settled              = false
  @volatile private var terminated = false

  // runs the writes on the shared I/O pool; tests replace it, a direct executor writes on the calling thread
  @volatile private[gridfs] var executor: Executor = GridFSIo.Executor

  /** Completed with the number of downloaded bytes on success, failed on any stream or write error and failed with a `CancellationException` after `cancel()`.
    */
  val done: Future[Long] = promise.future

  override def onSubscribe(s: Subscription): Unit =
    // Reactive Streams 2.5: a second subscription is cancelled, the first one stays active
    if (!subscription.compareAndSet(null, s)) {
      try s.unsubscribe()
      catch {
        case t: Throwable => logger.debug(t.getMessage, t)
      }
    }
    else if (terminated) unsubscribeGuarded(s)
    else requestGuarded(s)

  /** Stops the download: no write is admitted after this method returned (a write admitted just before may still start, it never overlaps the close), the
    * subscription is cancelled and the OutputStream is closed exactly once. A write that is already running is not interrupted, the stream is then closed right
    * after it (also when `cancel()` is called from inside that write). `done` fails with a `CancellationException` and `resultLength` is -1, as after an error.
    * Does not block: neither on a running write nor on a `request` of the subscription that is still running (the thread that runs it cancels the subscription
    * afterwards).
    */
  def cancel(): Unit = {
    terminateAndUnsubscribe(new CancellationException("The download was cancelled"), writerDone = false)
  }

  // terminates and, only for the winning call, cancels the subscription; an unsubscribe failure never escapes (as for closeStream)
  private def terminateAndUnsubscribe(e: Throwable, writerDone: Boolean): Unit =
    if (terminate(e, writerDone, unsubscribe = true)) ()

  // never waits for the lock: it marks the cancel and unsubscribes when the lock is free, otherwise the holder does it (see requestOne)
  // on the thread that holds the lock a cancel is left to the request that is running (no nested calls into the subscription)
  private def unsubscribeGuarded(s: Subscription): Unit = {
    cancelPending.set(true)
    var retry = true
    while (retry && !unsubscribed) {
      if (subscriptionLock.isHeldByCurrentThread) retry = false
      else if (subscriptionLock.tryLock()) {
        try unsubscribeLocked(s)
        finally subscriptionLock.unlock()
      }
      else retry = false
    }
  }

  // the lock is held: cancels the subscription once, a failure never escapes (as for closeStream)
  private def unsubscribeLocked(s: Subscription): Unit =
    if (!unsubscribed) {
      unsubscribed = true
      try s.unsubscribe()
      catch {
        case t: Throwable => logger.debug(t.getMessage, t)
      }
    }

  // requests one chunk; may wait for the lock, as it runs on the pool or the driver thread. No request after a cancel; a cancel that came in meanwhile is performed
  // before the lock is released and, for one that came in after that check, again after it
  private def requestOne(s: Subscription): Unit = {
    subscriptionLock.lock()
    try {
      if (!unsubscribed && !cancelPending.get()) {
        state.synchronized(outstanding += 1)
        s.request(1)
      }
      if (cancelPending.get()) unsubscribeLocked(s)
    }
    finally {
      subscriptionLock.unlock()
      if (cancelPending.get()) unsubscribeGuarded(s)
    }
  }

  // terminates the observer with a failure; the stream is closed and `done` failed by settle, i.e. here when nothing is in flight, otherwise by the last write when it ends
  // writerDone: the calling thread is the writer and its write has ended, so it is no longer in flight
  // a fatal error of the close (see settle) is rethrown after the subscription was cancelled
  private def terminate(e: Throwable, writerDone: Boolean = false, unsubscribe: Boolean = false): Boolean = {
    val won = state.synchronized {
      val won = !terminated
      if (won) {
        terminated = true
        resultLength.set(-1)
        completed.set(true)
        failure = e
      }
      if (writerDone) inFlight -= 1
      won
    }
    var fatal: Throwable = null
    try settle()
    catch {
      case t: Throwable => fatal = t
    }
    if (won && !e.isInstanceOf[CancellationException]) logger.debug(e.getMessage, e)
    if (won && unsubscribe) Option(subscription.get()).foreach(unsubscribeGuarded)
    if (fatal != null) throw fatal
    won
  }

  // once terminated and nothing is in flight: closes the stream (outside the lock) and only then fails `done`, so a waiter never sees an open stream
  // exactly one caller settles, after the values are set, so waiters and synchronous callbacks see the final state
  private def settle(): Unit = {
    val (run, e) = state.synchronized {
      if (terminated && inFlight == 0 && !settled) {
        settled = true
        (true, failure)
      }
      else (false, null)
    }
    if (run) {
      onIoThread {
        () =>
          val fatal = closeStream()
          if (e != null) promise.tryFailure(e)
          // a fatal error of the close is not swallowed: it goes to the thread that settles
          if (fatal != null) throw fatal
      }
    }
  }

  // closes run on the I/O pool, never on the driver thread; nothing is in flight when this is called. A thread of the pool (or the executor replaced by a test) runs it directly
  private def onIoThread(task: () => Unit): Unit =
    if (GridFSIo.isIoThread) task()
    else {
      val started = new AtomicBoolean(false)
      try
        executor.execute {
          () =>
            started.set(true)
            task()
        }
      catch {
        // a failure of the task itself is not a rejection
        case t: Throwable if started.get() => throw t
        case t: Throwable                  =>
          logger.debug(t.getMessage, t)
          task()
      }
    }

  // a failure of the close never escapes, a fatal error is returned for the caller to rethrow
  private def closeStream(): Throwable =
    if (streamClosed.compareAndSet(false, true)) {
      try {
        outputStream.close()
        null
      }
      catch {
        case NonFatal(t) =>
          logger.debug(t.getMessage, t)
          null
        case t: Throwable =>
          logger.debug(t.getMessage, t)
          t
      }
    }
    else null

  // false when the observer is already terminated or the chunk was not requested, otherwise a write (or the final close) may start: terminate only marks it, the stream stays open
  private def begin(): Boolean = {
    val (admitted, overflow) = state.synchronized {
      if (terminated) (false, false)
      else if (outstanding <= 0) (false, true)
      else {
        outstanding -= 1
        inFlight += 1
        (true, false)
      }
    }
    // more chunks than requested (Reactive Streams 1.1): the chunk is discarded, a write that is running is not touched
    if (overflow) terminateAndUnsubscribe(new IllegalStateException("The publisher delivered more chunks than requested"), writerDone = false)
    admitted
  }

  // a completion that arrived during the write is performed by the last write that ends
  private def end(): Unit = {
    val finish = state.synchronized {
      inFlight -= 1
      val finish = completePending && !terminated && inFlight == 0
      if (finish) {
        completePending = false
        inFlight = 1
      }
      finish
    }
    if (finish) finishCompletion() else settle()
  }

  /** Test hook, called right after the write and before the write ends. */
  private[gridfs] def afterWrite(): Unit = ()

  /** Must not be called concurrently (Reactive Streams 1.3). Returns at once: the chunk is copied and written on the I/O pool. */
  override def onNext(buffer: ByteBuffer): Unit =
    if (buffer == null) {
      // Reactive Streams 2.13: null is a violation, the download ends with it and the call throws
      val npe = new NullPointerException("onNext(null)")
      terminateAndUnsubscribe(npe, writerDone = false)
      throw npe
    }
    else if (begin()) {
      val bytes =
        try {
          val copy = new Array[Byte](buffer.remaining())
          buffer.get(copy, 0, copy.length)
          buffer.asInstanceOf[Buffer].clear()
          copy
        }
        catch {
          case NonFatal(t) =>
            terminateAndUnsubscribe(t, writerDone = true)
            null
          case t: Throwable =>
            // a fatal error: the download ends here, the error is not swallowed
            terminateAndUnsubscribe(t, writerDone = true)
            throw t
        }
      if (bytes != null) submit(bytes)
    }

  // chunks are written one after the other by one drain task at a time
  private def submit(bytes: Array[Byte]): Unit = {
    val start = state.synchronized {
      queue.add(bytes)
      val start = !draining
      draining = true
      start
    }
    if (start) {
      val started = new AtomicBoolean(false)
      try
        executor.execute {
          () =>
            started.set(true)
            drain()
        }
      catch {
        // a fatal error of the write of a synchronous executor is not a rejection
        case t: Throwable if started.get() => throw t
        // not accepted (e.g. a rejected execution): the download ends with this error
        case t: Throwable =>
          dropQueued()
          terminateAndUnsubscribe(t, writerDone = false)
      }
    }
  }

  private def drain(): Unit =
    try {
      var bytes = nextQueued()
      while (bytes != null) {
        write(bytes)
        bytes = nextQueued()
      }
    }
    catch {
      // a fatal error of the write (already handled there): the chunks still queued are dropped, then it reaches the uncaught exception handler
      case t: Throwable =>
        dropQueued()
        throw t
    }

  private def nextQueued(): Array[Byte] = state.synchronized {
    val bytes = queue.poll()
    if (bytes == null) draining = false
    bytes
  }

  private def dropQueued(): Unit = {
    state.synchronized {
      inFlight -= queue.size()
      queue.clear()
      draining = false
    }
    settle()
  }

  private def write(bytes: Array[Byte]): Unit = {
    var ended       = false
    var requestMore = false
    try {
      // a chunk queued before cancel() or an error is dropped
      if (!terminated) {
        outputStream.write(bytes)
        afterWrite()
        state.synchronized {
          if (!terminated) resultLength.addAndGet(bytes.length.toLong)
        }
        requestMore = true
      }
    }
    catch {
      // a write error ends the download: stop the driver from streaming further chunks that would be discarded
      case e: InterruptedException =>
        ended = true
        terminateAndUnsubscribe(e, writerDone = true)
        Thread.currentThread.interrupt()
      case NonFatal(t) =>
        ended = true
        terminateAndUnsubscribe(t, writerDone = true)
      case t: Throwable =>
        // a fatal error: the download ends here (no hanging download), the error is not swallowed
        ended = true
        terminateAndUnsubscribe(t, writerDone = true)
        throw t
    }
    finally if (!ended) end()
    if (requestMore && !terminated) requestNext()
  }

  // the next chunk is requested after the write of the previous one has finished
  private def requestNext(): Unit =
    Option(subscription.get()).foreach(requestGuarded)

  // a failing request ends the download, a fatal error is rethrown after that
  private def requestGuarded(s: Subscription): Unit =
    try requestOne(s)
    catch {
      case NonFatal(t)  => terminateAndUnsubscribe(t, writerDone = false)
      case t: Throwable =>
        terminateAndUnsubscribe(t, writerDone = false)
        throw t
    }

  override def onError(e: Throwable): Unit = {
    // Reactive Streams 2.13: null is a violation, the download ends with it and the call throws
    val err = if (e == null) new NullPointerException("onError(null)") else e
    terminate(err)
    if (e == null) throw err
  }

  override def onComplete(): Unit = {
    val finish = state.synchronized {
      if (terminated) false
      else if (inFlight > 0) {
        // the write in flight completes the download when it has ended
        completePending = true
        false
      }
      else {
        inFlight = 1
        true
      }
    }
    if (finish) finishCompletion()
  }

  // runs with inFlight == 1 held for the close
  private def finishCompletion(): Unit = onIoThread(
    () => finishCompletionNow()
  )

  private def finishCompletionNow(): Unit =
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
      case NonFatal(t)  => onError(t)
      case t: Throwable =>
        // a fatal error: the download ends here, the error is not swallowed
        onError(t)
        throw t
    }
    finally end()
}

object GridFSStreamObserver {

  /** Creates an observer that writes a download to the stream. */
  def apply(outputStream: OutputStream): GridFSStreamObserver = new GridFSStreamObserver(outputStream)
}
