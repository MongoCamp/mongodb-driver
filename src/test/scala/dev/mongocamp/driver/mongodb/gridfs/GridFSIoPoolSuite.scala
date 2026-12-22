package dev.mongocamp.driver.mongodb.gridfs

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription

/** RED: identity equality (A), bounded daemon pool with the library class loader (C), close on the I/O thread (F). */
class GridFSIoPoolSuite extends munit.FunSuite with GridFSObserverTestSupport {

  private val prefix = "mongocamp-gridfs-io-"

  test("GridFSStreamObservable and GridFSStreamObserver use identity equality") {
    val in  = new ByteArrayInputStream(Array[Byte](1))
    val out = new java.io.ByteArrayOutputStream()
    val o1  = GridFSStreamObservable(in, 4)
    val o2  = GridFSStreamObservable(in, 4)
    val b1  = GridFSStreamObserver(out)
    val b2  = GridFSStreamObserver(out)
    assertNotEquals(o1, o2)
    assertNotEquals(b1, b2)
    val set = new java.util.HashSet[Any]()
    set.add(o1); set.add(o2); set.add(b1); set.add(b2)
    assertEquals(set.size(), 4)
  }

  test("I/O pool threads use the library class loader as context class loader and are daemons") {
    val custom   = new java.net.URLClassLoader(Array.empty[java.net.URL], null)
    val previous = Thread.currentThread().getContextClassLoader
    val seen     = new LinkedBlockingQueue[(ClassLoader, Boolean)]()
    Thread.currentThread().setContextClassLoader(custom)
    try
      GridFSIo.Executor.execute(
        () => seen.add((Thread.currentThread().getContextClassLoader, Thread.currentThread().isDaemon))
      )
    finally Thread.currentThread().setContextClassLoader(previous)
    val (loader, daemon) = seen.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(loader ne custom, "the pool thread inherited the submitter's context class loader")
    assert(loader == null || loader == GridFSIo.getClass.getClassLoader, "unexpected context class loader " + loader)
    assert(daemon)
  }

  test("the default I/O pool is unbounded: blocked tasks do not hold back later ones") {
    assertEquals(GridFSIo.maxThreads, Int.MaxValue)
    val pool    = GridFSIo.newExecutor(None)
    val total   = 40
    val release = new CountDownLatch(1)
    val started = new CountDownLatch(total)
    try {
      (1 to total).foreach {
        _ =>
          pool.execute {
            () =>
              started.countDown()
              release.await(blockedWriteSeconds, TimeUnit.SECONDS)
          }
      }
      assert(started.await(timeoutSeconds, TimeUnit.SECONDS), "not every blocked task got its own thread")
    }
    finally {
      release.countDown()
      pool.shutdown()
    }
  }

  test("a bounded I/O pool never runs more threads than its limit") {
    val max      = 3
    val pool     = GridFSIo.newExecutor(Some(max))
    val total    = max + 5
    val release  = new CountDownLatch(1)
    val finished = new CountDownLatch(total)
    val threads  = ConcurrentHashMap.newKeySet[String]()
    try {
      (1 to total).foreach {
        _ =>
          pool.execute {
            () =>
              threads.add(Thread.currentThread().getName)
              try release.await(blockedWriteSeconds, TimeUnit.SECONDS)
              finally finished.countDown()
          }
      }
      Thread.sleep(500)
      assert(threads.size() <= max, s"${threads.size()} threads for a limit of $max")
    }
    finally release.countDown()
    assert(finished.await(timeoutSeconds, TimeUnit.SECONDS), "queued tasks did not run")
    pool.shutdown()
  }

  test("download: the OutputStream is closed on an I/O thread") {
    val closeThreads = new LinkedBlockingQueue[String]()
    val out          = new OutputStream {
      override def write(b: Int): Unit = ()
      override def close(): Unit       = closeThreads.add(Thread.currentThread().getName)
    }
    val sub      = new StubSubscription()
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(sub)
    observer.onNext(ByteBuffer.wrap(chunk(1)))
    observer.onComplete()
    assertEquals(doneLength(observer), 4L)
    val closeThread = closeThreads.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(closeThread != null && closeThread.startsWith(prefix), "close ran on " + closeThread)
  }

  test("download: the OutputStream is closed on an I/O thread after onError") {
    val closeThreads = new LinkedBlockingQueue[String]()
    val out          = new OutputStream {
      override def write(b: Int): Unit = ()
      override def close(): Unit       = closeThreads.add(Thread.currentThread().getName)
    }
    val observer = GridFSStreamObserver(out)
    observer.onSubscribe(new StubSubscription())
    observer.onError(new RuntimeException("boom"))
    val closeThread = closeThreads.poll(timeoutSeconds, TimeUnit.SECONDS)
    assert(closeThread != null && closeThread.startsWith(prefix), "close ran on " + closeThread)
  }

  test("upload cancelled mid-read: the InputStream is closed at once on a pool thread, which releases the blocked read") {
    val readStarted = new CountDownLatch(1)
    val closed      = new CountDownLatch(1)
    val readEnded   = new CountDownLatch(1)
    val closes      = new AtomicInteger(0)
    val in          = new InputStream {
      override def read(): Int                                   = read(new Array[Byte](1), 0, 1)
      override def read(b: Array[Byte], off: Int, len: Int): Int =
        try {
          readStarted.countDown()
          closed.await(blockedWriteSeconds, TimeUnit.SECONDS)
          throw new java.io.IOException("Stream closed")
        }
        finally readEnded.countDown()
      override def close(): Unit = {
        closes.incrementAndGet()
        closed.countDown()
      }
    }
    var subscription: Subscription = null
    val errors                     = new AtomicInteger(0)
    val observer                   = new Observer[ByteBuffer] {
      override def onSubscribe(s: Subscription): Unit = subscription = s
      override def onNext(b: ByteBuffer): Unit        = ()
      override def onError(t: Throwable): Unit        = errors.incrementAndGet()
      override def onComplete(): Unit                 = ()
    }
    GridFSStreamObservable(in, 4).subscribe(observer)
    subscription.request(1)
    assert(readStarted.await(timeoutSeconds, TimeUnit.SECONDS), "the read did not start")
    subscription.unsubscribe()
    assert(readEnded.await(timeoutSeconds, TimeUnit.SECONDS), "the blocked read was not released")
    Thread.sleep(200)
    assertEquals(errors.get(), 0)
    assertEquals(closes.get(), 1)
  }
}
