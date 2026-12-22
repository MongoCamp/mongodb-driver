package dev.mongocamp.driver.mongodb.pagination

import dev.mongocamp.driver.mongodb.operation.ControlledObservable
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    val requested                                       = new java.util.concurrent.atomic.AtomicLong(0)
    val unsubscribed                                    = new java.util.concurrent.atomic.AtomicBoolean(false)
    @volatile var observer: Observer[? >: Int]          = null
    override def subscribe(o: Observer[? >: Int]): Unit = {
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
    (1 to 10).foreach(
      i => source.observer.onNext(i)
    )
    (1 to 10).foreach(
      _ => it.next()
    )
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
    val late                    = new java.util.concurrent.atomic.AtomicBoolean(false)
    var obs: Observer[? >: Int] = null
    val source                  = new Observable[Int] {
      override def subscribe(o: Observer[? >: Int]): Unit = obs = o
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
      override def subscribe(observer: Observer[? >: Int]): Unit =
        observer.onSubscribe(new Subscription {
          override def request(n: Long): Unit  = observer.onError(new IllegalStateException("boom"))
          override def unsubscribe(): Unit     = ()
          override def isUnsubscribed: Boolean = false
        })
    }
    val it = new BlockingObservableIterator[Int](failing, 10, 10.seconds)
    val e  = intercept[IllegalStateException](it.hasNext)
    assertEquals(e.getMessage, "boom")
  }

  test("no element within maxWait throws TimeoutException") {
    val silent = new Observable[Int] {
      override def subscribe(observer: Observer[? >: Int]): Unit =
        observer.onSubscribe(new Subscription {
          override def request(n: Long): Unit  = ()
          override def unsubscribe(): Unit     = ()
          override def isUnsubscribed: Boolean = false
        })
    }
    val it = new BlockingObservableIterator[Int](silent, 10, 200.millis)
    intercept[TimeoutException](it.hasNext)
  }

  test("interrupt in hasNext closes iterator") {
    val silent = new ControlledObservable(None, 60000)
    val it     = new BlockingObservableIterator[Int](silent, 10, 10.seconds)
    val thrown = new AtomicReference[Throwable](null)
    val done   = new CountDownLatch(1)
    val flag   = new AtomicReference[java.lang.Boolean](null)
    val worker = new Thread(new Runnable {
      override def run(): Unit = {
        try { it.hasNext; () }
        catch { case e: Throwable => thrown.set(e); flag.set(Thread.currentThread().isInterrupted) }
        finally done.countDown()
      }
    })
    worker.setDaemon(true)
    worker.start()
    assert(silent.requestedLatch.await(5, TimeUnit.SECONDS), "no demand was requested")
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (worker.getState != Thread.State.TIMED_WAITING && worker.getState != Thread.State.WAITING && System.nanoTime() < deadline) Thread.sleep(1)
    worker.interrupt()
    assert(done.await(5, TimeUnit.SECONDS), "hasNext did not return after interrupt")
    assert(thrown.get().isInstanceOf[InterruptedException], s"expected InterruptedException but got ${thrown.get()}")
    assert(silent.awaitCancelled(1), "upstream was not cancelled")
    assertEquals(flag.get(), java.lang.Boolean.FALSE, "the interrupt flag must be cleared when InterruptedException is thrown")
  }

}
