package dev.mongocamp.driver.mongodb.gridfs

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import scala.util.Try

/** Shared pool for the blocking stream I/O of GridFS (reading the streams of uploads and writing the OutputStreams of downloads), also used to close these streams.
  *
  * The pool has at most `maxThreads` threads: the system property `dev.mongocamp.mongodb.gridfs.ioThreads` (default `max(4, 2 * availableProcessors)`). Further tasks
  * wait in a queue, so up to `maxThreads` transfers make progress in parallel and more of them wait for a free thread. Every upload or download has only one task in
  * flight at a time and the tasks never wait for each other, so queueing cannot deadlock. A stream that blocks forever occupies one thread. Idle threads disappear
  * after 60 seconds. The threads are daemons, so they never keep the JVM alive, and their context class loader is the class loader of this library (not the one of the
  * thread that happened to start the pool).
  */
object GridFSIo {

  /** Name of the system property that limits the number of I/O threads. It is read once, when this object is initialized. */
  val ThreadsProperty = "dev.mongocamp.mongodb.gridfs.ioThreads"

  private val threadCounter = new AtomicInteger(0)

  /** Marks the threads of the pool, so code can tell whether it already runs on an I/O thread. */
  private final class IoThread(runnable: Runnable, name: String) extends Thread(runnable, name)

  /** The effective limit of I/O threads. */
  private[mongodb] val maxThreads: Int =
    Option(System.getProperty(ThreadsProperty))
      .flatMap(value => Try(value.trim.toInt).toOption)
      .filter(_ > 0)
      .getOrElse(math.max(4, Runtime.getRuntime.availableProcessors() * 2))

  private[mongodb] def isIoThread: Boolean = Thread.currentThread().isInstanceOf[IoThread]

  // typed as Executor: the pool is shared, nobody may shut it down
  private[mongodb] val Executor: java.util.concurrent.Executor = {
    val loader = GridFSIo.getClass.getClassLoader
    val pool = new ThreadPoolExecutor(
      maxThreads,
      maxThreads,
      60L,
      TimeUnit.SECONDS,
      new LinkedBlockingQueue[Runnable](),
      new ThreadFactory {
        override def newThread(runnable: Runnable): Thread = {
          val thread = new IoThread(runnable, "mongocamp-gridfs-io-" + threadCounter.incrementAndGet())
          thread.setDaemon(true)
          thread.setContextClassLoader(loader)
          thread
        }
      }
    )
    pool.allowCoreThreadTimeOut(true)
    pool
  }
}
