package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.InputStream
import scala.util.control.NonFatal

/** Reads a file for an upload, several chunks per call and without a copy of the data. The stream is opened by the first call.
  *
  * `nextChunks`, `remainingBytes` and `close` block, so they belong on a thread of the I/O pool.
  *
  * @param size
  *   the current size of the file. It is only a hint for the number of chunks to read next, the content ends where the stream ends.
  */
private[gridfs] class GridFSFileReader(open: () => InputStream, size: () => Long, chunkSizeBytes: Int) extends LazyLogging {

  // guards the closing, so a caller of close returns only after the stream is closed
  private val closeLock                     = new Object
  private var closed                        = false
  private var position                      = 0L
  @volatile private var stream: InputStream = null
  @volatile private var failure: Throwable  = null

  /** The bytes that are left according to the size of the file. 0 when the size is unknown: a missing file fails when it is opened. */
  def remainingBytes(): Long =
    try math.max(0L, size() - position)
    catch {
      case NonFatal(t) =>
        logger.debug(t.getMessage, t)
        0L
    }

  /** Reads up to `count` chunks and whether the file has ended. Only the last chunk of the file can be shorter than the chunk size, there is no empty one. The
    * stream is closed at the end of the file and after an error. Must not be called again before the previous call has finished.
    */
  def nextChunks(count: Int): (Vector[Array[Byte]], Boolean) =
    try {
      val source = opened()
      val chunks = Vector.newBuilder[Array[Byte]]
      var read   = 0
      var ended  = false
      while (read < count && !ended) {
        checkActive()
        val chunk = source.readNBytes(chunkSizeBytes)
        if (chunk.length > 0) chunks += chunk
        position += chunk.length
        read += 1
        ended = chunk.length < chunkSizeBytes
      }
      if (ended) close()
      (chunks.result(), ended)
    }
    catch {
      case t: Throwable =>
        close()
        // a read that was interrupted by the cancel fails with the reason of the cancel
        throw Option(failure).getOrElse(t)
    }

  /** A running and all later calls of `nextChunks` fail with the error. Does not block, the caller has to call `close`. */
  def cancel(t: Throwable): Unit = failure = t

  /** Closes the stream, also while it is read by another thread. */
  def close(): Unit = closeLock.synchronized {
    if (stream != null && !closed) {
      closed = true
      try stream.close()
      catch {
        case NonFatal(t) => logger.debug(t.getMessage, t)
      }
    }
  }

  private def checkActive(): Unit = if (failure != null) throw failure

  private def opened(): InputStream = {
    checkActive()
    if (stream == null) stream = open()
    // cancelled while the stream was being opened: the error path closes it
    checkActive()
    stream
  }
}
