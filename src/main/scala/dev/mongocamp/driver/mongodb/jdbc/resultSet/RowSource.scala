package dev.mongocamp.driver.mongodb.jdbc.resultSet

import dev.mongocamp.driver.mongodb.GenericObservable
import org.mongodb.scala.bson.collection.immutable.Document
import java.sql.SQLException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.duration.Duration

/** Forward only source of the rows of a result set. */
private[jdbc] trait RowSource {
  def hasNext: Boolean
  def next(): Document
  def close(): Unit

  /** Number of rows loaded (fetched from the server or held in memory) so far. */
  def fetched: Int

  /** The rows the metadata is built from. */
  def metadataRows: Iterable[Document]
}

/** The rows of an already loaded result, read by an iterator over a `Vector` (no index lookups, O(1) per row). `close()` releases the rows. */
private[jdbc] class ListRowSource(rows: Vector[Document]) extends RowSource {
  private var all: Vector[Document]    = rows
  private var iterator: Iterator[Document] = rows.iterator

  override def hasNext: Boolean = iterator.hasNext

  override def next(): Document = iterator.next()

  override def close(): Unit = {
    all = Vector.empty
    iterator = Iterator.empty
  }

  override def fetched: Int = all.size

  override def metadataRows: Iterable[Document] = all
}

/** Reads the rows of a query lazily from a Reactive Streams source.
  *
  * The rows are requested in batches of `batchSize`: the first batch is awaited by the constructor (an error or a timeout before the first row is thrown
  * there, a later one is thrown by `hasNext`), every further batch is requested when the previous one is consumed. The queue is filled by the driver
  * threads and read by the caller thread only; `wait` bounds each wait for the next row (`Duration.Inf` waits without limit). `close()` cancels the
  * subscription, the cursor on the server is killed by the driver.
  */
private[jdbc] class ObservableRowSource(observable: Observable[Document], batchSize: Int, wait: Duration) extends RowSource {
  require(batchSize > 0, "batchSize must be positive")

  private object Complete
  // put into the queue by close(): wakes a reader that waits for the next rows
  private object Closed
  private case class Failed(error: Throwable)

  private val queue     = new LinkedBlockingQueue[AnyRef]()
  private val delivered = new AtomicInteger(0)
  private val lock      = new Object

  // guarded by `lock`: the subscription may arrive after (or concurrently with) a close
  private var subscription: Subscription = _
  @volatile private var closed: Boolean  = false
  // the subscription is cancelled (by close() or by a timeout): no further rows are requested
  @volatile private var upstreamCancelled: Boolean = false

  // only touched by the caller thread (the constructor included)
  private var outstanding: Long       = batchSize.toLong
  private var head: Document          = _
  private var terminal: AnyRef        = _
  private var firstBatch: Vector[Document] = Vector.empty
  private var firstIterator: Iterator[Document] = Iterator.empty

  observable.subscribe(new Observer[Document] {
    override def onSubscribe(s: Subscription): Unit = lock.synchronized {
      if (upstreamCancelled) s.unsubscribe()
      else {
        subscription = s
        s.request(batchSize.toLong)
      }
    }

    override def onNext(doc: Document): Unit = {
      delivered.incrementAndGet()
      if (!upstreamCancelled) queue.add(doc)
    }

    override def onError(e: Throwable): Unit = if (!closed) queue.add(Failed(e))

    override def onComplete(): Unit = if (!closed) queue.add(Complete)
  })

  awaitFirstBatch()

  private def take(): AnyRef =
    if (wait.isFinite) {
      val item = queue.poll(wait.toNanos, TimeUnit.NANOSECONDS)
      if (item == null) throw new TimeoutException("timed out waiting for the next rows after " + wait)
      item
    }
    else queue.take()

  private def awaitFirstBatch(): Unit = {
    val builder = Vector.newBuilder[Document]
    var count   = 0
    try {
      while (count < batchSize && terminal == null) {
        take() match {
          case doc: Document =>
            builder += doc
            count += 1
            outstanding -= 1
          case Complete      => terminal = Complete
          case failed: Failed => if (count == 0) throw failed.error else terminal = failed
          case Closed         => throw new SQLException("Closed result")
          case other          => throw new IllegalStateException("unexpected " + other)
        }
      }
    }
    catch {
      // a timeout with some rows is reported after them, without any row it is the error of the query itself
      case e: TimeoutException if count > 0 =>
        terminal = Failed(e)
        cancelUpstream()
      case e: Throwable =>
        close()
        throw e
    }
    firstBatch = builder.result()
    firstIterator = firstBatch.iterator
  }

  private def requestMore(): Unit = lock.synchronized {
    if (!upstreamCancelled && subscription != null) subscription.request(batchSize.toLong)
  }

  private def cancelUpstream(): Unit = lock.synchronized {
    upstreamCancelled = true
    if (subscription != null) subscription.unsubscribe()
  }

  override def hasNext: Boolean = {
    if (closed) throw new SQLException("Closed result")
    else if (head != null) true
    else if (firstIterator.hasNext) {
      head = firstIterator.next()
      true
    }
    else if (terminal != null) endOfRows()
    else {
      if (outstanding <= 0) {
        outstanding = batchSize.toLong
        requestMore()
      }
      val item =
        try take()
        catch {
          // a timeout ends the result: the cursor is cancelled and every further call throws it again
          case e: TimeoutException =>
            terminal = Failed(e)
            cancelUpstream()
            throw e
        }
      item match {
        case doc: Document =>
          outstanding -= 1
          head = doc
          true
        case Complete       =>
          terminal = Complete
          false
        case failed: Failed =>
          terminal = failed
          throw failed.error
        case Closed         => throw new SQLException("Closed result")
        case other          => throw new IllegalStateException("unexpected " + other)
      }
    }
  }

  private def endOfRows(): Boolean = terminal match {
    case failed: Failed => throw failed.error
    case _              => false
  }

  override def next(): Document = {
    if (!hasNext) throw new NoSuchElementException("no more rows")
    val doc = head
    head = null
    doc
  }

  override def close(): Unit = {
    closed = true
    cancelUpstream()
    queue.clear()
    queue.add(Closed)
  }

  /** Rows delivered by the driver so far (the rows waiting in the queue included). */
  override def fetched: Int = delivered.get()

  /** The rows of the first batch. */
  override def metadataRows: Iterable[Document] = firstBatch
}
