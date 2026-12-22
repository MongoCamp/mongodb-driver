package dev.mongocamp.driver.mongodb.database

import com.mongodb.client.model.changestream.{ ChangeStreamDocument => JChangeStreamDocument }
import com.typesafe.scalalogging.LazyLogging
import com.typesafe.scalalogging.Logger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentLinkedQueue
import org.mongodb.scala.model.changestream.ChangeStreamDocument
import org.mongodb.scala.Document
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.util.control.NonFatal
import scala.util.Failure
import scala.util.Success
import scala.util.Try

/** Shared subscription, cancellation and error handling of change observers. An exception thrown by the error or decode error callback is caught and logged, it
  * never reaches the driver. `T` is the element type seen by the reactive stream, `A` the document type of the DAO.
  *
  * The same observer can be attached to several change streams: it keeps every subscription it receives and `close()` / `cancel()` cancels all of them.
  * `onErrorCallback` is only called for an error that terminates a stream (`onError` of the reactive stream); an event that cannot be decoded goes to
  * `onDecodeErrorCallback` and the stream continues.
  */
abstract class CancellableChangeObserver[T, A](onErrorCallback: Throwable => Unit, onDecodeErrorCallback: Throwable => Unit = ChangeObserver.LogDecodeError)
    extends Observer[T]
    with AutoCloseable
    with LazyLogging {

  private val subscriptions = new ConcurrentLinkedQueue[Subscription]()
  private val cancelled     = new AtomicBoolean(false)

  def isCancelled: Boolean = cancelled.get()

  /** Cancels all change streams of this observer. Idempotent and thread-safe. A subscription that arrives after this call is cancelled as soon as it arrives.
    * After it returns no new event is delivered; a callback that was already being delivered may still finish.
    */
  def cancel(): Unit = {
    if (cancelled.compareAndSet(false, true)) {
      // every subscription is handed over atomically, so exactly one of cancel() and onSubscribe() unsubscribes it
      var subscription = subscriptions.poll()
      while (subscription != null) {
        subscription.unsubscribe()
        subscription = subscriptions.poll()
      }
    }
  }

  /** Number of subscriptions that are attached and not yet cancelled. */
  private[mongodb] def activeSubscriptions: Int = subscriptions.size()

  override def close(): Unit = cancel()

  override def onSubscribe(subscription: Subscription): Unit = {
    if (cancelled.get()) subscription.unsubscribe()
    else {
      subscriptions.add(subscription)
      // close() may have run between the check and the add: whoever takes the subscription back out of the queue unsubscribes it
      if (cancelled.get()) {
        if (subscriptions.remove(subscription)) subscription.unsubscribe()
      }
      else subscription.request(Long.MaxValue) // Request data
    }
  }

  override def onError(throwable: Throwable): Unit = {
    // the stream has ended: its subscription no longer counts as active
    removeEnded()
    if (!cancelled.get()) {
      logger.error(throwable.getMessage, throwable)
      try onErrorCallback(throwable)
      catch {
        // an exception of the user's callback must not propagate into the driver's reactive stream
        case NonFatal(callbackFailure) => logger.error(s"The error callback of the change observer failed: ${callbackFailure.getMessage}", callbackFailure)
      }
    }
  }

  override def onComplete(): Unit = removeEnded()

  // onError / onComplete carry no subscription: drop the ones that are unsubscribed already and, with a single subscription (the common case), the one that ended.
  // With several live subscriptions the ended one cannot be told apart, it stays until cancel() (unsubscribing an ended subscription is harmless).
  private def removeEnded(): Unit = {
    val removed = subscriptions.removeIf(_.isUnsubscribed)
    // only when nothing was removed: otherwise the remaining one may be a live subscription that must stay for cancel()
    if (!removed && subscriptions.size() == 1) subscriptions.poll()
  }

  /** An event whose full document cannot be decoded: reported to the decode error callback, the stream continues. A failing callback is logged. */
  protected def decodeFailed(failure: Throwable): Unit =
    if (!cancelled.get()) {
      try onDecodeErrorCallback(failure)
      catch {
        case NonFatal(callbackFailure) =>
          logger.error(s"The decode error callback of the change observer failed: ${callbackFailure.getMessage}", callbackFailure)
      }
    }

  /** Entry point for the DAO adapter. `decode` turns a raw document into the DAO's type `A`; `passThrough` is true when `A` is `Document`. */
  private[mongodb] def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A, passThrough: Boolean): Unit

}

/** Observer for the change events of a collection. A plain class with identity `equals` and `hashCode`: every instance has its own subscription and
  * cancellation state. `onErrorCallback` receives the errors that terminate the stream, `onDecodeError` the events that cannot be decoded to `A` (default:
  * logged at WARN, the stream continues).
  */
class ChangeObserver[A](
  val onChangeCallback: ChangeStreamDocument[A] => Unit,
  val onErrorCallback: Throwable => Unit = _ => (),
  val onDecodeError: Throwable => Unit = ChangeObserver.LogDecodeError
) extends CancellableChangeObserver[ChangeStreamDocument[A], A](onErrorCallback, onDecodeError) {

  override def onNext(changeDocument: ChangeStreamDocument[A]): Unit = {
    if (!isCancelled) onChangeCallback(changeDocument)
  }

  /** Delivers a correctly typed `ChangeStreamDocument[A]` whose full documents are decoded; decoding failures go to the decode error callback. */
  override private[mongodb] def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A, passThrough: Boolean): Unit = {
    if (!isCancelled) {
      if (passThrough) onNext(raw.asInstanceOf[ChangeStreamDocument[A]])
      else
        Try(ChangeEvent.convert(raw, decode)) match {
          case Success(converted) => onNext(converted)
          case Failure(failure)   => decodeFailed(failure)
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
final class TypedChangeObserver[A](
  callback: ChangeEvent[A] => Unit,
  errorCallback: Throwable => Unit,
  decodeErrorCallback: Throwable => Unit = ChangeObserver.LogDecodeError
) extends CancellableChangeObserver[ChangeEvent[A], A](errorCallback, decodeErrorCallback) {

  override def onNext(event: ChangeEvent[A]): Unit = {
    if (!isCancelled) callback(event)
  }

  override private[mongodb] def onRawEvent(raw: ChangeStreamDocument[Document], decode: Document => A, passThrough: Boolean): Unit = {
    if (!isCancelled) {
      Try(ChangeEvent.toEvent(raw, decode)) match {
        case Success(event)   => onNext(event)
        case Failure(failure) => decodeFailed(failure)
      }
    }
  }

}

object ChangeObserver {

  private val decodeLogger = Logger("dev.mongocamp.driver.mongodb.database.ChangeObserver")

  /** Default decode error callback: logs at WARN and lets the stream continue. */
  val LogDecodeError: Throwable => Unit = failure => decodeLogger.warn(s"A change event could not be decoded and is dropped: ${failure.getMessage}", failure)

  /** Creates an observer for the change events of a collection. */
  def apply[A](
    onChangeCallback: ChangeStreamDocument[A] => Unit,
    onErrorCallback: Throwable => Unit = _ => (),
    onDecodeError: Throwable => Unit = LogDecodeError
  ): ChangeObserver[A] = new ChangeObserver[A](onChangeCallback, onErrorCallback, onDecodeError)

  /** Creates an observer whose events carry the full document decoded to `A`. Decoding failures go to `onDecodeError` (default: logged at WARN),
    * `onErrorCallback` only receives stream errors.
    */
  def typed[A](
    onChangeCallback: ChangeEvent[A] => Unit,
    onErrorCallback: Throwable => Unit = _ => (),
    onDecodeError: Throwable => Unit = LogDecodeError
  ): TypedChangeObserver[A] =
    new TypedChangeObserver[A](onChangeCallback, onErrorCallback, onDecodeError)

}
