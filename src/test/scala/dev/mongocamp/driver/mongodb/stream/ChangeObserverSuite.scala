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

  test("an exception thrown by the error callback does not escape onError") {
    val observer = ChangeObserver[String](_ => (), _ => throw new IllegalStateException("callback failed"))
    observer.onError(new RuntimeException("boom"))
    val typed = dev.mongocamp.driver.mongodb.database.ChangeObserver.typed[String](_ => (), _ => throw new IllegalStateException("callback failed"))
    typed.onError(new RuntimeException("boom"))
  }

  test("a subscription is unsubscribed at most once when cancel races onSubscribe (characterization)") {
    val failures = new AtomicInteger(0)
    (1 to 300).foreach {
      _ =>
        val fake     = new FakeSubscription
        val observer = ChangeObserver[String](_ => ())
        val barrier  = new java.util.concurrent.CyclicBarrier(2)
        val t1 = new Thread(() => { barrier.await(); observer.onSubscribe(fake) })
        val t2 = new Thread(() => { barrier.await(); observer.cancel() })
        t1.start(); t2.start(); t1.join(); t2.join()
        if (fake.unsubscribeCount.get() != 1) failures.incrementAndGet()
    }
    assertEquals(failures.get(), 0)
  }

  test("a cancelled observer unsubscribes every subscription it receives, also a second one") {
    val first    = new FakeSubscription
    val second   = new FakeSubscription
    val observer = ChangeObserver[String](_ => ())
    observer.onSubscribe(first)
    observer.cancel()
    observer.onSubscribe(second)
    assertEquals(first.unsubscribeCount.get(), 1)
    assertEquals(second.unsubscribeCount.get(), 1)
  }

  test("copy (characterization) creates a fresh observer that is not cancelled together with the original") {
    val observer = ChangeObserver[String](_ => ())
    observer.close()
    val copied = observer.copy()
    assert(observer.isCancelled)
    assert(!copied.isCancelled)
  }

}
