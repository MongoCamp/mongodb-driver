package dev.mongocamp.driver.mongodb.database

import com.typesafe.scalalogging.LazyLogging
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import scala.util.Failure
import scala.util.Success
import scala.util.Try
import org.mongodb.scala.model.changestream.ChangeStreamDocument
import org.mongodb.scala.Document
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

  /** Entry point for the DAO adapter. Plain observers receive the raw event (an unchecked cast unless `A` is `Document`). */
  private[mongodb] def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A): Unit =
    onNext(raw.asInstanceOf[ChangeStreamDocument[A]])

}

/** A change event with the full document decoded to `A` (`None` when the event carries no full document). */
case class ChangeEvent[A](raw: ChangeStreamDocument[Document], fullDocument: Option[A])

object ChangeEvent {

  private[mongodb] def toEvent[A](raw: ChangeStreamDocument[Document], decode: Document => A): ChangeEvent[A] =
    ChangeEvent(raw, Option(raw.getFullDocument).map(decode))

}

private[mongodb] final class TypedChangeObserver[A](callback: ChangeEvent[A] => Unit, errorCallback: Throwable => Unit)
    extends ChangeObserver[A](_ => (), errorCallback) {

  override private[mongodb] def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A): Unit = {
    if (!isCancelled) {
      Try(ChangeEvent.toEvent(raw, decode)) match {
        case Success(event)   => if (!isCancelled) callback(event)
        case Failure(failure) => onError(failure)
      }
    }
  }

}

object ChangeObserver {

  /** Creates an observer whose events carry the full document decoded to `A` instead of an unchecked cast. Decoding failures go to `onErrorCallback`. */
  def typed[A](onChangeCallback: ChangeEvent[A] => Unit, onErrorCallback: Throwable => Unit = _ => ()): ChangeObserver[A] =
    new TypedChangeObserver[A](onChangeCallback, onErrorCallback)

}
