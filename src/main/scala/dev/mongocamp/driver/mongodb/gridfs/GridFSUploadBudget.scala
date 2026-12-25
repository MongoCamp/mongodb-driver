package dev.mongocamp.driver.mongodb.gridfs

import java.util.ArrayDeque
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.util.Try

/** Limits the memory of the chunks that all running uploads hold together. A chunk is reserved before it is read from the source and given back after it is
  * stored. Waiting uploads are served in the order of their arrival. A reservation larger than the whole budget is reduced to the budget, so it waits until
  * nothing else is reserved instead of waiting forever.
  */
private[gridfs] class GridFSUploadBudget(val totalBytes: Long) {
  require(totalBytes > 0, "totalBytes must be positive, was " + totalBytes)

  // guarded by this
  private var available = totalBytes
  private val waiting   = new ArrayDeque[(Long, Promise[Unit])]()

  private def limited(bytes: Long): Long = math.min(bytes, totalBytes)

  def availableBytes: Long = synchronized(available)

  /** Reserves the bytes when they are free and no other upload waits for memory. */
  def tryAcquire(bytes: Long): Boolean = synchronized {
    val free = waiting.isEmpty && available >= limited(bytes)
    if (free) available -= limited(bytes)
    free
  }

  /** Reserves the bytes as soon as they are free. The caller must not hold another reservation while it waits, otherwise uploads could block each other. */
  def acquire(bytes: Long): Future[Unit] = synchronized {
    if (tryAcquire(bytes)) Future.unit
    else {
      val promise = Promise[Unit]()
      waiting.add((limited(bytes), promise))
      promise.future
    }
  }

  /** Gives back `count` reservations of `bytes`. */
  def release(bytes: Long, count: Int = 1): Unit = {
    var granted = List[Promise[Unit]]()
    synchronized {
      available += limited(bytes) * count
      while (!waiting.isEmpty && waiting.peek()._1 <= available) {
        val (size, promise) = waiting.poll()
        available -= size
        granted = promise :: granted
      }
    }
    granted.reverse.foreach(_.trySuccess(()))
  }
}

object GridFSUploadBudget {

  /** Name of the system property that sets the memory for the chunks of all running uploads in bytes. It is read once, when this object is initialized. */
  val MemoryProperty = "dev.mongocamp.mongodb.gridfs.uploadMemoryBytes"

  /** The budget of all uploads of this JVM, one eighth of the maximum heap unless the system property sets it. */
  private[gridfs] val Shared: GridFSUploadBudget = new GridFSUploadBudget(
    configuredBytes(Option(System.getProperty(MemoryProperty))).getOrElse(math.max(1L, Runtime.getRuntime.maxMemory() / 8))
  )

  private[gridfs] def configuredBytes(value: Option[String]): Option[Long] =
    value
      .flatMap(
        v => Try(v.trim.toLong).toOption
      )
      .filter(_ > 0)
}
