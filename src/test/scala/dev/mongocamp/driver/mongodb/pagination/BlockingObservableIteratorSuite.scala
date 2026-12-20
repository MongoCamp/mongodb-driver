package dev.mongocamp.driver.mongodb.pagination

import java.util.concurrent.TimeoutException
import munit.FunSuite
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.duration._

class BlockingObservableIteratorSuite extends FunSuite {

  test("yields all elements in order with a small prefetch") {
    val it = new BlockingObservableIterator[Int](Observable(1 to 1000), 10, 10.seconds)
    try assertEquals(it.toList, (1 to 1000).toList)
    finally it.close()
  }

  private class Recording extends Observable[Int] {
    val requested    = new java.util.concurrent.atomic.AtomicLong(0)
    val unsubscribed = new java.util.concurrent.atomic.AtomicBoolean(false)
    @volatile var observer: Observer[_ >: Int] = _
    override def subscribe(o: Observer[_ >: Int]): Unit = {
      observer = o
      o.onSubscribe(new Subscription {
        override def request(n: Long): Unit  = requested.addAndGet(n)
        override def unsubscribe(): Unit     = unsubscribed.set(true)
        override def isUnsubscribed: Boolean = unsubscribed.get()
      })
    }
  }

  test("close cancels the subscription and requests in prefetch chunks") {
    val source = new Recording
    val it     = new BlockingObservableIterator[Int](source, 10, 10.seconds)
    assertEquals(source.requested.get(), 10L)
    (1 to 10).foreach(i => source.observer.onNext(i))
    (1 to 10).foreach(_ => it.next())
    assertEquals(source.requested.get(), 20L)
    assert(!source.unsubscribed.get())
    it.close()
    assert(source.unsubscribed.get())
  }

  test("timeout cancels the subscription") {
    val source = new Recording
    val it     = new BlockingObservableIterator[Int](source, 10, 100.millis)
    intercept[TimeoutException](it.hasNext)
    assert(source.unsubscribed.get())
  }

  test("a subscription arriving after close is cancelled") {
    val late = new java.util.concurrent.atomic.AtomicBoolean(false)
    var obs: Observer[_ >: Int] = null
    val source = new Observable[Int] {
      override def subscribe(o: Observer[_ >: Int]): Unit = obs = o
    }
    val it = new BlockingObservableIterator[Int](source, 10, 10.seconds)
    it.close()
    obs.onSubscribe(new Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = late.set(true)
      override def isUnsubscribed: Boolean = late.get()
    })
    assert(late.get())
  }

  test("onError is rethrown from hasNext") {
    val failing = new Observable[Int] {
      override def subscribe(observer: Observer[_ >: Int]): Unit =
        observer.onSubscribe(new Subscription {
          override def request(n: Long): Unit = observer.onError(new IllegalStateException("boom"))
          override def unsubscribe(): Unit    = ()
          override def isUnsubscribed: Boolean = false
        })
    }
    val it = new BlockingObservableIterator[Int](failing, 10, 10.seconds)
    val e  = intercept[IllegalStateException](it.hasNext)
    assertEquals(e.getMessage, "boom")
  }

  test("no element within maxWait throws TimeoutException") {
    val silent = new Observable[Int] {
      override def subscribe(observer: Observer[_ >: Int]): Unit =
        observer.onSubscribe(new Subscription {
          override def request(n: Long): Unit  = ()
          override def unsubscribe(): Unit     = ()
          override def isUnsubscribed: Boolean = false
        })
    }
    val it = new BlockingObservableIterator[Int](silent, 10, 200.millis)
    intercept[TimeoutException](it.hasNext)
  }

}
