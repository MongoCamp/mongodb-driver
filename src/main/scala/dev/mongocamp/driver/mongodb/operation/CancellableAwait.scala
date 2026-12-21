package dev.mongocamp.driver.mongodb.operation

import java.util.concurrent.TimeoutException
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.Duration
import scala.concurrent.Await
import scala.concurrent.Promise

/** Blocks for the result of an Observable and cancels the subscription when the wait times out or the waiting thread is interrupted. */
private[mongodb] object CancellableAwait {

  def all[C](observable: Observable[C], maxWait: Duration): Seq[C] = {
    val buffer = ArrayBuffer.empty[C]
    await(observable, maxWait, Long.MaxValue, (c: C) => { buffer += c; false }, () => buffer.toList)
  }

  def headOption[C](observable: Observable[C], maxWait: Duration): Option[C] = {
    var first: Option[C] = None
    await(observable, maxWait, 1L, (c: C) => { first = Some(c); true }, () => first)
  }

  /** `onElement` returns true when no further element is needed; the subscription is cancelled then and the wait completes. */
  private def await[C, R](observable: Observable[C], maxWait: Duration, demand: Long, onElement: C => Boolean, result: () => R): R = {
    val promise                                   = Promise[Unit]()
    @volatile var subscription: Subscription      = null
    @volatile var cancelled                       = false

    def cancel(): Unit = {
      cancelled = true
      if (subscription != null) subscription.unsubscribe()
    }

    observable.subscribe(new Observer[C] {
      override def onSubscribe(s: Subscription): Unit = {
        subscription = s
        if (cancelled) s.unsubscribe()
        else s.request(demand)
      }
      override def onNext(value: C): Unit = {
        if (!promise.isCompleted && onElement(value)) {
          promise.trySuccess(())
          cancel()
        }
      }
      override def onError(e: Throwable): Unit = { promise.tryFailure(e); () }
      override def onComplete(): Unit          = { promise.trySuccess(()); () }
    })

    try {
      Await.ready(promise.future, maxWait)
      promise.future.value.get.get
      result()
    }
    catch {
      case e: TimeoutException =>
        cancel()
        throw e
      case e: InterruptedException =>
        cancel()
        throw e
    }
  }

}
