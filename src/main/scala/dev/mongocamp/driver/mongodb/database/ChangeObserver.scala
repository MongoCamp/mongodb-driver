package dev.mongocamp.driver.mongodb.database

import com.mongodb.client.model.changestream.{ ChangeStreamDocument => JChangeStreamDocument }
import com.typesafe.scalalogging.LazyLogging
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.mongodb.scala.model.changestream.ChangeStreamDocument
import org.mongodb.scala.Document
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.util.Failure
import scala.util.Success
import scala.util.Try
import scala.util.control.NonFatal

/** Shared subscription, cancellation and error handling of change observers. An exception thrown by the error callback is caught and logged, it never reaches the driver. `T` is the element type seen by the reactive stream, `A` the document type of the DAO. */
abstract class CancellableChangeObserver[T, A](onErrorCallback: Throwable => Unit) extends Observer[T] with AutoCloseable with LazyLogging {

  private val subscriptionRef = new AtomicReference[Subscription]()
  private val cancelled       = new AtomicBoolean(false)
  private val unsubscribed    = new AtomicBoolean(false)

  // cancel() and onSubscribe() may both see a cancelled observer with a subscription, the single CAS makes sure it is unsubscribed exactly once
  private def unsubscribeOnce(subscription: Subscription): Unit =
    if (unsubscribed.compareAndSet(false, true)) subscription.unsubscribe()

  def isCancelled: Boolean = cancelled.get()

  /** Cancels the change stream. Idempotent and thread-safe. If called before the subscription arrives, the subscription is cancelled as soon as it arrives. No callbacks fire afterwards. */
  def cancel(): Unit = {
    if (cancelled.compareAndSet(false, true)) {
      val subscription = subscriptionRef.get()
      if (subscription != null) unsubscribeOnce(subscription)
    }
  }

  override def close(): Unit = cancel()

  override def onSubscribe(subscription: Subscription): Unit = {
    if (cancelled.get()) unsubscribeOnce(subscription)
    else {
      subscriptionRef.set(subscription)
      // close() may have run between the check and the set
      if (cancelled.get()) unsubscribeOnce(subscription)
      else subscription.request(Long.MaxValue) // Request data
    }
  }

  override def onError(throwable: Throwable): Unit = {
    if (!cancelled.get()) {
      logger.error(throwable.getMessage, throwable)
      try onErrorCallback(throwable)
      catch {
        // an exception of the user's callback must not propagate into the driver's reactive stream
        case NonFatal(callbackFailure) => logger.error(s"The error callback of the change observer failed: ${callbackFailure.getMessage}", callbackFailure)
      }
    }
  }

  override def onComplete(): Unit = {}

  /** Entry point for the DAO adapter. `decode` turns a raw document into the DAO's type `A`; `passThrough` is true when `A` is `Document`. */
  private[mongodb] def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A, passThrough: Boolean): Unit

}

/** Observer for the change events of a collection. As a case class, `copy` creates a new, independent observer with its own subscription and cancellation state: cancelling the original does not cancel the copy and vice versa. */
case class ChangeObserver[A](
  onChangeCallback: ChangeStreamDocument[A] => Unit,
  onErrorCallback: Throwable => Unit = _ => ()
) extends CancellableChangeObserver[ChangeStreamDocument[A], A](onErrorCallback) {

  override def onNext(changeDocument: ChangeStreamDocument[A]): Unit = {
    if (!isCancelled) onChangeCallback(changeDocument)
  }

  /** Delivers a correctly typed `ChangeStreamDocument[A]` whose full documents are decoded; decoding failures go to the error callback. */
  private[mongodb] override def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A, passThrough: Boolean): Unit = {
    if (!isCancelled) {
      if (passThrough) onNext(raw.asInstanceOf[ChangeStreamDocument[A]])
      else
        Try(ChangeEvent.convert(raw, decode)) match {
          case Success(converted) => onNext(converted)
          case Failure(failure)   => onError(failure)
        }
    }
  }

}

/** A change event with the full document decoded to `A` (`None` when the event carries no full document). */
case class ChangeEvent[A](raw: ChangeStreamDocument[Document], fullDocument: Option[A])

object ChangeEvent {

  private[mongodb] def toEvent[A](raw: ChangeStreamDocument[Document], decode: Document => A): ChangeEvent[A] =
    ChangeEvent(raw, Option(raw.getFullDocument).map(decode))

  /** Copies every field of the raw event and decodes the full documents. */
  private[mongodb] def convert[A](raw: ChangeStreamDocument[Document], decode: Document => A): ChangeStreamDocument[A] =
    new JChangeStreamDocument[A](
      raw.getOperationTypeString,
      raw.getResumeToken,
      raw.getNamespaceDocument,
      raw.getNamespaceTypeString,
      raw.getDestinationNamespaceDocument,
      Option(raw.getFullDocument).map(decode).getOrElse(null.asInstanceOf[A]),
      Option(raw.getFullDocumentBeforeChange).map(decode).getOrElse(null.asInstanceOf[A]),
      raw.getDocumentKey,
      raw.getClusterTime,
      raw.getUpdateDescription,
      raw.getTxnNumber,
      raw.getLsid,
      raw.getWallTime,
      raw.getSplitEvent,
      raw.getExtraElements
    )

}

/** Observer whose events carry the full document decoded to `A`. Exceptions thrown by the change callback are not caught. */
final class TypedChangeObserver[A](callback: ChangeEvent[A] => Unit, errorCallback: Throwable => Unit)
    extends CancellableChangeObserver[ChangeEvent[A], A](errorCallback) {

  override def onNext(event: ChangeEvent[A]): Unit = {
    if (!isCancelled) callback(event)
  }

  private[mongodb] override def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A, passThrough: Boolean): Unit = {
    if (!isCancelled) {
      Try(ChangeEvent.toEvent(raw, decode)) match {
        case Success(event)   => onNext(event)
        case Failure(failure) => onError(failure)
      }
    }
  }

}

object ChangeObserver {

  /** Creates an observer whose events carry the full document decoded to `A`. Decoding failures go to `onErrorCallback`. */
  def typed[A](onChangeCallback: ChangeEvent[A] => Unit, onErrorCallback: Throwable => Unit = _ => ()): TypedChangeObserver[A] =
    new TypedChangeObserver[A](onChangeCallback, onErrorCallback)

}
