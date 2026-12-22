package dev.mongocamp.driver.mongodb.operation

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import munit.FunSuite
import scala.concurrent.duration._

class CancellableAwaitSuite extends FunSuite {

  test("timeout cancels subscription") {
    val slow = new ControlledObservable(None, 50)
    intercept[TimeoutException](CancellableAwait.all(slow, 10.millis))
    assert(slow.awaitCancelled(1), "subscription was not cancelled")
  }

  test("interrupt cancels subscription") {
    val slow   = new ControlledObservable(None, 50)
    val thrown = new AtomicReference[Throwable](null)
    val done   = new CountDownLatch(1)
    val worker = new Thread(new Runnable {
      override def run(): Unit = {
        try { CancellableAwait.all(slow, 10.seconds); () }
        catch { case e: Throwable => thrown.set(e) }
        finally done.countDown()
      }
    })
    worker.setDaemon(true)
    worker.start()
    assert(slow.requestedLatch.await(5, TimeUnit.SECONDS), "no demand was requested")
    worker.interrupt()
    assert(done.await(5, TimeUnit.SECONDS), "await did not return after interrupt")
    assert(thrown.get().isInstanceOf[InterruptedException], s"expected InterruptedException but got ${thrown.get()}")
    assert(slow.awaitCancelled(1), "subscription was not cancelled")
  }

  test("all collects every element") {
    val finite = new ControlledObservable(Some(1000), 0)
    assertEquals(CancellableAwait.all(finite, 10.seconds), (1 to 1000).toList)
  }

  test("headOption cancels after first") {
    val endless = new ControlledObservable(None, 1)
    assertEquals(CancellableAwait.headOption(endless, 10.seconds), Some(1))
    assert(endless.awaitCancelled(1), "subscription was not cancelled")
  }

  test("results uses it") {
    val slow = new ControlledObservable(None, 50)
    import ObservableIncludes._
    intercept[TimeoutException](slow.results(10.millis))
    assert(slow.awaitCancelled(1), "subscription was not cancelled")
  }

}
