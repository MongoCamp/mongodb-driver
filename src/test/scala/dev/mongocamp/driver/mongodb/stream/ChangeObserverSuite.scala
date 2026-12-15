package dev.mongocamp.driver.mongodb.stream

import dev.mongocamp.driver.mongodb.database.ChangeObserver
import java.util.concurrent.atomic.AtomicInteger
import org.mongodb.scala.model.changestream.ChangeStreamDocument
import org.mongodb.scala.Subscription

class ChangeObserverSuite extends munit.FunSuite {

  private class FakeSubscription extends Subscription {
    val unsubscribeCount = new AtomicInteger(0)
    @volatile var requested: Long = 0
    override def request(n: Long): Unit = requested += n
    override def unsubscribe(): Unit    = unsubscribeCount.incrementAndGet()
    override def isUnsubscribed: Boolean = unsubscribeCount.get() > 0
  }

  test("close unsubscribes the subscription") {
    val fake     = new FakeSubscription
    val observer = ChangeObserver[String](_ => ())
    observer.onSubscribe(fake)
    assert(!observer.isCancelled)
    observer.close()
    assertEquals(fake.unsubscribeCount.get(), 1)
    assert(observer.isCancelled)
  }

  test("close is idempotent") {
    val fake     = new FakeSubscription
    val observer = ChangeObserver[String](_ => ())
    observer.onSubscribe(fake)
    observer.close()
    observer.close()
    observer.cancel()
    assertEquals(fake.unsubscribeCount.get(), 1)
  }

  test("onError invokes the error callback") {
    var seen: Throwable = null
    val boom            = new RuntimeException("boom")
    val observer        = ChangeObserver[String](_ => (), t => seen = t)
    observer.onError(boom)
    assertEquals(seen, boom)
  }

  test("onError without error callback does not throw") {
    ChangeObserver[String](_ => ()).onError(new RuntimeException("boom"))
  }

  test("close before onSubscribe cancels as soon as the subscription arrives") {
    val fake     = new FakeSubscription
    val observer = ChangeObserver[String](_ => ())
    observer.close()
    assert(observer.isCancelled)
    observer.onSubscribe(fake)
    assertEquals(fake.unsubscribeCount.get(), 1)
    assertEquals(fake.requested, 0L)
  }

  test("onSubscribe requests unbounded demand") {
    val fake = new FakeSubscription
    ChangeObserver[String](_ => ()).onSubscribe(fake)
    assertEquals(fake.requested, Long.MaxValue)
  }

  test("no more callbacks after close") {
    val changes = new AtomicInteger(0)
    val errors  = new AtomicInteger(0)
    val observer = ChangeObserver[String](_ => changes.incrementAndGet(), _ => errors.incrementAndGet())
    observer.onSubscribe(new FakeSubscription)
    observer.onNext(null.asInstanceOf[ChangeStreamDocument[String]])
    assertEquals(changes.get(), 1)
    observer.close()
    observer.onNext(null.asInstanceOf[ChangeStreamDocument[String]])
    observer.onError(new RuntimeException("late"))
    assertEquals(changes.get(), 1)
    assertEquals(errors.get(), 0)
  }

}
