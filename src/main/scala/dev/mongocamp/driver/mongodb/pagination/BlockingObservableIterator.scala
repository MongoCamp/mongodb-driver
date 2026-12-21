package dev.mongocamp.driver.mongodb.pagination

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.duration.Duration

/** Blocking, back-pressured iterator over an Observable. Demand is requested in chunks of `prefetch`, so at most `prefetch` elements are buffered. */
private[mongodb] final class BlockingObservableIterator[A](observable: Observable[A], prefetch: Int, maxWait: Duration)
    extends Iterator[A]
    with AutoCloseable {

  require(prefetch > 0, "prefetch must be greater than 0")

  private sealed trait Signal
  private case class Next(value: A)        extends Signal
  private case class Failed(e: Throwable)  extends Signal
  private case object Completed            extends Signal

  private val queue                                   = new LinkedBlockingQueue[Signal]()
  @volatile private var subscription: Subscription    = null
  @volatile private var closed                        = false
  private var head: Option[Signal]                    = None
  private var finished                                = false
  private var consumed                                = 0

  observable.subscribe(new Observer[A] {
    override def onSubscribe(s: Subscription): Unit = {
      subscription = s
      if (closed) s.unsubscribe()
      else s.request(prefetch.toLong)
    }
    override def onNext(result: A): Unit            = queue.put(Next(result))
    override def onError(e: Throwable): Unit        = queue.put(Failed(e))
    override def onComplete(): Unit                 = queue.put(Completed)
  })

  override def hasNext: Boolean = {
    if (finished || closed) false
    else {
      if (head.isEmpty) {
        val signal =
          try if (maxWait.isFinite) queue.poll(maxWait.toMillis, TimeUnit.MILLISECONDS) else queue.take()
          catch {
            case e: InterruptedException =>
              close()
              Thread.currentThread().interrupt()
              throw e
          }
        if (signal == null) {
          close()
          throw new TimeoutException(s"no element received within $maxWait")
        }
        head = Some(signal)
      }
      head.get match {
        case Next(_) => true
        case Completed =>
          finished = true
          false
        case Failed(e) =>
          finished = true
          close()
          throw e
      }
    }
  }

  override def next(): A = {
    if (!hasNext) throw new NoSuchElementException("next on empty iterator")
    val value = head.get match {
      case Next(v) => v
      case _       => throw new NoSuchElementException("next on empty iterator")
    }
    head = None
    consumed += 1
    if (consumed == prefetch) {
      consumed = 0
      if (subscription != null) subscription.request(prefetch.toLong)
    }
    value
  }

  override def close(): Unit = {
    closed = true
    if (subscription != null) subscription.unsubscribe()
  }

}
