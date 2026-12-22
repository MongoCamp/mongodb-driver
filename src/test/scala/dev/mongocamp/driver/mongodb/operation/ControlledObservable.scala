package dev.mongocamp.driver.mongodb.operation

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription

/** Test observable with a controlled publisher: records `request` and `cancel` and emits on its own thread, one element per demanded unit after `delayMillis`.
  * `total = None` emits forever.
  */
class ControlledObservable(total: Option[Int], delayMillis: Long) extends Observable[Int] {

  val requested              = new AtomicLong(0)
  val cancelled              = new AtomicBoolean(false)
  private val completed      = new AtomicBoolean(false)
  val requestedLatch         = new CountDownLatch(1)
  val cancelledLatch         = new CountDownLatch(1)
  @volatile private var next = 0

  private val executor = Executors.newSingleThreadExecutor(
    (r: Runnable) => {
      val t = new Thread(r, "controlled-observable")
      t.setDaemon(true)
      t
    }
  )

  def awaitCancelled(seconds: Long): Boolean = cancelledLatch.await(seconds, TimeUnit.SECONDS)

  override def subscribe(observer: Observer[? >: Int]): Unit =
    observer.onSubscribe(new Subscription {
      override def request(n: Long): Unit = {
        requested.addAndGet(n)
        requestedLatch.countDown()
        if (!cancelled.get()) executor.submit(new Runnable {
          override def run(): Unit = {
            var emitted = 0L
            while (!cancelled.get() && emitted < n && total.forall(next < _)) {
              if (delayMillis > 0) Thread.sleep(delayMillis)
              if (!cancelled.get()) {
                next += 1
                emitted += 1
                observer.onNext(next)
              }
            }
            if (!cancelled.get() && total.exists(next >= _) && completed.compareAndSet(false, true)) {
              observer.onComplete()
            }
          }
        })
        ()
      }
      override def unsubscribe(): Unit = {
        cancelled.set(true)
        cancelledLatch.countDown()
        executor.shutdown()
      }
      override def isUnsubscribed: Boolean = cancelled.get()
    })

}
