package dev.mongocamp.driver.mongodb.gridfs

import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/** Shared pool for the blocking stream I/O of GridFS (reading the streams of uploads and writing the OutputStreams of downloads).
  *
  * A cached pool: a read may block for as long as the user's stream takes, so every concurrent upload or download needs its own thread, and idle threads
  * disappear after 60 seconds. The threads are daemons, so they never keep the JVM alive.
  */
object GridFSIo {

  private val threadCounter = new AtomicInteger(0)

  // typed as Executor: the pool is shared, nobody may shut it down
  private[mongodb] val Executor: java.util.concurrent.Executor = Executors.newCachedThreadPool(new ThreadFactory {
    override def newThread(runnable: Runnable): Thread = {
      val thread = new Thread(runnable, "mongocamp-gridfs-io-" + threadCounter.incrementAndGet())
      thread.setDaemon(true)
      thread
    }
  })
}
