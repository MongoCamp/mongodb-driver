package dev.mongocamp.driver.mongodb.database

import com.typesafe.scalalogging.LazyLogging
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.mongodb.scala.model.changestream.ChangeStreamDocument
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription

case class ChangeObserver[A](
  onChangeCallback: ChangeStreamDocument[A] => Unit,
  onErrorCallback: Throwable => Unit = _ => ()
) extends Observer[ChangeStreamDocument[A]]
    with AutoCloseable
    with LazyLogging {

  private val subscriptionRef = new AtomicReference[Subscription]()
  private val cancelled       = new AtomicBoolean(false)

  def isCancelled: Boolean = cancelled.get()

  /** Cancels the change stream. Idempotent and thread-safe. If called before the subscription arrives, the subscription is cancelled as soon as it arrives. No callbacks fire afterwards. */
  def cancel(): Unit = {
    if (cancelled.compareAndSet(false, true)) {
      val subscription = subscriptionRef.get()
      if (subscription != null) subscription.unsubscribe()
    }
  }

  override def close(): Unit = cancel()

  override def onSubscribe(subscription: Subscription): Unit = {
    if (cancelled.get()) subscription.unsubscribe()
    else {
      subscriptionRef.set(subscription)
      // close() may have run between the check and the set
      if (cancelled.get()) subscription.unsubscribe()
      else subscription.request(Long.MaxValue) // Request data
    }
  }

  override def onNext(changeDocument: ChangeStreamDocument[A]): Unit = {
    if (!cancelled.get()) onChangeCallback(changeDocument)
  }

  override def onError(throwable: Throwable): Unit = {
    if (!cancelled.get()) {
      logger.error(throwable.getMessage, throwable)
      onErrorCallback(throwable)
    }
  }

  override def onComplete(): Unit = {}

}
