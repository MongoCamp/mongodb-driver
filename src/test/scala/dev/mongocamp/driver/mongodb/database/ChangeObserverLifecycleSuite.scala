package dev.mongocamp.driver.mongodb.database

import java.util.concurrent.atomic.AtomicInteger
import org.mongodb.scala.Subscription

/** RED: identity equality (A), all subscriptions cancelled (D), separate decode error callback (E). */
class ChangeObserverLifecycleSuite extends munit.FunSuite {

  private class FakeSubscription extends Subscription {
    val unsubscribeCount                 = new AtomicInteger(0)
    override def request(n: Long): Unit  = ()
    override def unsubscribe(): Unit     = unsubscribeCount.incrementAndGet()
    override def isUnsubscribed: Boolean = unsubscribeCount.get() > 0
  }

  test("ChangeObserver instances with the same arguments are not equal") {
    val callback: org.mongodb.scala.model.changestream.ChangeStreamDocument[String] => Unit = _ => ()
    val a                                                                                   = ChangeObserver[String](callback)
    val b                                                                                   = ChangeObserver[String](callback)
    assertNotEquals(a, b)
    val set = new java.util.HashSet[Any]()
    set.add(a)
    set.add(b)
    assertEquals(set.size(), 2)
  }

  test("an observer attached to two streams cancels both subscriptions on close") {
    val first    = new FakeSubscription
    val second   = new FakeSubscription
    val observer = ChangeObserver[String](
      _ => ()
    )
    observer.onSubscribe(first)
    observer.onSubscribe(second)
    observer.close()
    assertEquals(first.unsubscribeCount.get(), 1)
    assertEquals(second.unsubscribeCount.get(), 1)
  }

  test("a subscription is removed when its stream completes or fails") {
    val completed = ChangeObserver[String](
      _ => ()
    )
    completed.onSubscribe(new FakeSubscription)
    assertEquals(completed.activeSubscriptions, 1)
    completed.onComplete()
    assertEquals(completed.activeSubscriptions, 0)
    val failed = ChangeObserver[String](
      _ => ()
    )
    failed.onSubscribe(new FakeSubscription)
    failed.onError(new RuntimeException("boom"))
    assertEquals(failed.activeSubscriptions, 0)
  }

  test("a live subscription is not dropped when another one ends and reports isUnsubscribed itself") {
    val ended = new FakeSubscription {
      override def isUnsubscribed: Boolean = true
    }
    val live     = new FakeSubscription
    val observer = ChangeObserver[String](
      _ => ()
    )
    observer.onSubscribe(ended)
    observer.onSubscribe(live)
    observer.onComplete()
    assertEquals(observer.activeSubscriptions, 1)
    observer.close()
    assertEquals(live.unsubscribeCount.get(), 1)
  }

  test("a subscription arriving after close is cancelled too") {
    val first    = new FakeSubscription
    val second   = new FakeSubscription
    val observer = ChangeObserver[String](
      _ => ()
    )
    observer.onSubscribe(first)
    observer.close()
    observer.onSubscribe(second)
    assertEquals(first.unsubscribeCount.get(), 1)
    assertEquals(second.unsubscribeCount.get(), 1)
  }

  // a null raw event makes the decode step fail, which is all that is needed to reach the decode error path
  test("a decode failure calls onDecodeError and not onError (ChangeObserver)") {
    val decodeErrors = new AtomicInteger(0)
    val errors       = new AtomicInteger(0)
    val observer     = ChangeObserver[String](_ => (), _ => errors.incrementAndGet(), _ => decodeErrors.incrementAndGet())
    observer.onRawEvent(null, _ => "x", passThrough = false)
    assertEquals(decodeErrors.get(), 1)
    assertEquals(errors.get(), 0)
  }

  test("a decode failure calls onDecodeError and not onError (typed observer)") {
    val decodeErrors = new AtomicInteger(0)
    val errors       = new AtomicInteger(0)
    val observer     = ChangeObserver.typed[String](_ => (), _ => errors.incrementAndGet(), _ => decodeErrors.incrementAndGet())
    observer.onRawEvent(null, _ => "x", passThrough = false)
    assertEquals(decodeErrors.get(), 1)
    assertEquals(errors.get(), 0)
  }

  test("without onDecodeError a decode failure does not reach onError") {
    val errors   = new AtomicInteger(0)
    val observer = ChangeObserver[String](_ => (), _ => errors.incrementAndGet())
    observer.onRawEvent(null, _ => "x", passThrough = false)
    assertEquals(errors.get(), 0)
  }
}
