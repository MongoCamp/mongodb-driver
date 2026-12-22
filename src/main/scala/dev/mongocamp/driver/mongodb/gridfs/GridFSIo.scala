package dev.mongocamp.driver.mongodb.gridfs

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import scala.util.Try

/** Shared pool for the blocking stream I/O of GridFS (reading the streams of uploads and writing the OutputStreams of downloads), also used to close a stream
  * that is cancelled (the close is a task of its own, so it never runs on the cancelling driver thread).
  *
  * By default the pool is unbounded (cached-pool semantics): every task gets a thread at once, so streams that depend on each other (a download into a
  * PipedOutputStream whose reader is an upload) and callbacks that block on another GridFS operation cannot starve. The system property
  * `dev.mongocamp.mongodb.gridfs.ioThreads` sets an optional limit; further tasks then wait in a queue. A limit can deadlock coupled streams and callbacks that
  * block on a pool task (they wait for a thread that only they could free), so use it only without such code. A stream that blocks forever occupies one thread.
  * Idle threads disappear after 60 seconds. The threads are daemons, so they never keep the JVM alive (wait for `done` before the JVM exits, a queued close is
  * lost otherwise), and their context class loader is the class loader of this library (not the one of the thread that happened to start the pool).
  */
object GridFSIo {

  /** Name of the system property that limits the number of I/O threads. It is read once, when this object is initialized. */
  val ThreadsProperty = "dev.mongocamp.mongodb.gridfs.ioThreads"

  private val threadCounter = new AtomicInteger(0)

  /** Marks the threads of the pool, so code can tell whether it already runs on an I/O thread. */
  final private class IoThread(runnable: Runnable, name: String) extends Thread(runnable, name)

  /** The configured limit of I/O threads, `Int.MaxValue` when the pool is unbounded (default). */
  private[mongodb] val maxThreads: Int = configuredLimit.getOrElse(Int.MaxValue)

  private def configuredLimit: Option[Int] =
    Option(System.getProperty(ThreadsProperty))
      .flatMap(
        value => Try(value.trim.toInt).toOption
      )
      .filter(_ > 0)

  private[mongodb] def isIoThread: Boolean = Thread.currentThread().isInstanceOf[IoThread]

  /** Creates a pool: unbounded for `None`, otherwise with at most `maxThreads` threads and a queue. */
  private[mongodb] def newExecutor(maxThreads: Option[Int]): ThreadPoolExecutor = {
    val loader  = GridFSIo.getClass.getClassLoader
    val factory = new ThreadFactory {
      override def newThread(runnable: Runnable): Thread = {
        val thread = new IoThread(runnable, "mongocamp-gridfs-io-" + threadCounter.incrementAndGet())
        thread.setDaemon(true)
        thread.setContextClassLoader(loader)
        thread
      }
    }
    maxThreads match {
      case Some(n) =>
        val pool = new ThreadPoolExecutor(n, n, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue[Runnable](), factory)
        pool.allowCoreThreadTimeOut(true)
        pool
      case None =>
        new ThreadPoolExecutor(0, Int.MaxValue, 60L, TimeUnit.SECONDS, new SynchronousQueue[Runnable](), factory)
    }
  }

  // typed as Executor: the pool is shared, nobody may shut it down
  private[mongodb] val Executor: java.util.concurrent.Executor = newExecutor(configuredLimit)
}
