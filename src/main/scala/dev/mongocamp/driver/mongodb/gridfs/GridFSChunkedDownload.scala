package dev.mongocamp.driver.mongodb.gridfs

import com.mongodb.MongoGridFSException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.gridfs.GridFSFile
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Sorts.ascending
import org.mongodb.scala.Document
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.util.control.NonFatal

/** Downloads a file from GridFS with `chunksPerBatch` chunks per response of the database, fewer for chunks larger than 256 KiB (see `batchSizeFor`). The
  * download of the MongoDB Java driver sets no batch size, so every response has up to 16 MB.
  *
  * Every chunk is published as one buffer, on demand of the subscriber. A missing chunk, a chunk of an unexpected size and a chunk too many end the download
  * with a `MongoGridFSException` that names the file and the chunk. A cancel closes the cursor. The download starts with the first request, an observable can
  * be subscribed more than once.
  *
  * With a known `file` only the chunks are queried, otherwise `findFile` loads the length and the chunk size first.
  */
private[gridfs] class GridFSChunkedDownload(
  id: ObjectId,
  file: Option[GridFSFileInfo],
  findFile: => Observable[GridFSFile],
  chunks: MongoCollection[Document],
  chunksPerBatch: Int
) extends Observable[ByteBuffer] {
  require(chunksPerBatch > 0, "chunksPerBatch must be positive, was " + chunksPerBatch)

  override def subscribe(observer: Observer[? >: ByteBuffer]): Unit = {
    val download = new Download(observer)
    observer.onSubscribe(download)
    download.release()
  }

  private class Download(observer: Observer[? >: ByteBuffer]) extends Subscription {
    private val terminated = new AtomicBoolean(false)
    private val cancelled  = new AtomicBoolean(false)
    // guards the fields below, never held while a subscription or the observer is called
    private val lock = new Object
    // onSubscribe has returned
    private var released = false
    private var started  = false
    // requested before the query of the chunks was subscribed
    private var demand = 0L
    // the running query: first the one of the file, then the one of the chunks
    private var query: Subscription  = null
    private var chunksRunning        = false
    private var violation: Throwable = null

    override def request(n: Long): Unit =
      if (n <= 0) {
        val error  = new IllegalArgumentException("3.9 Rule violation: request must be positive, was " + n)
        val signal = lock.synchronized {
          // signalled by release, no signal before onSubscribe has returned (reactive streams 1.3)
          if (!released) violation = error
          released
        }
        if (signal) fail(error)
      }
      else {
        val running = lock.synchronized {
          if (chunksRunning) query
          else {
            demand = if (Long.MaxValue - demand < n) Long.MaxValue else demand + n
            null
          }
        }
        if (running != null) running.request(n) else startWhenReady()
      }

    override def unsubscribe(): Unit = {
      cancelled.set(true)
      terminate()
    }

    override def isUnsubscribed: Boolean = cancelled.get()

    def release(): Unit = {
      val error = lock.synchronized {
        released = true
        violation
      }
      if (error != null) fail(error) else startWhenReady()
    }

    private def startWhenReady(): Unit = {
      val start = lock.synchronized {
        val start = released && demand > 0 && !started
        if (start) started = true
        start
      }
      if (start && !terminated.get()) {
        try
          file match {
            case Some(info) => readChunks(info)
            case None       => findFile.subscribe(new FileObserver)
          }
        catch {
          case NonFatal(t) => fail(t)
        }
      }
    }

    private def readChunks(info: GridFSFileInfo): Unit =
      if (info.length == 0) complete()
      else
        chunks
          .find(equal("files_id", id))
          .sort(ascending("n"))
          .batchSize(GridFSChunkedDownload.batchSizeFor(chunksPerBatch, info.chunkSize))
          .subscribe(new ChunkObserver(info))

    // true for the one call that ends the download
    private def terminate(): Boolean =
      if (terminated.compareAndSet(false, true)) {
        val running = lock.synchronized(query)
        if (running != null) running.unsubscribe()
        true
      }
      else false

    private def fail(t: Throwable): Unit =
      if (terminate()) observer.onError(t)

    private def complete(): Unit =
      if (terminated.compareAndSet(false, true)) observer.onComplete()

    // a query that was subscribed after the end of the download is cancelled
    private def register(s: Subscription, ofChunks: Boolean): Unit = {
      val initialDemand = lock.synchronized {
        query = s
        chunksRunning = ofChunks
        demand
      }
      if (terminated.get()) s.unsubscribe()
      else s.request(if (ofChunks) initialDemand else Long.MaxValue)
    }

    private class FileObserver extends Observer[GridFSFile] {
      private var file: Option[GridFSFile] = None

      override def onSubscribe(s: Subscription): Unit = register(s, ofChunks = false)

      override def onNext(result: GridFSFile): Unit = file = Some(result)

      override def onError(e: Throwable): Unit = fail(e)

      override def onComplete(): Unit =
        file match {
          case _ if terminated.get() => ()
          case None                  => fail(new MongoGridFSException(s"File not found: $id"))
          // before the check of the chunk size, which an empty file does not need
          case Some(f) if f.getLength == 0 => complete()
          case Some(f)                     =>
            try readChunks(GridFSFileInfo.fromFile(f))
            catch {
              case NonFatal(t) => fail(t)
            }
        }
    }

    private class ChunkObserver(file: GridFSFileInfo) extends Observer[Document] {
      private val chunkSize      = file.chunkSize.toLong
      private val numberOfChunks = (file.length - 1) / chunkSize + 1
      private var next           = 0L

      private def error(message: String): MongoGridFSException = new MongoGridFSException(s"$message (file $id, ${file.fileName})")

      override def onSubscribe(s: Subscription): Unit = register(s, ofChunks = true)

      override def onNext(chunk: Document): Unit =
        if (!terminated.get()) {
          try {
            val buffer = checkedData(chunk)
            next += 1
            observer.onNext(buffer)
          }
          catch {
            case NonFatal(t) => fail(t)
          }
        }

      private def checkedData(chunk: Document): ByteBuffer = {
        val document = chunk.toBsonDocument
        val n        = document.getNumber("n").longValue()
        if (next >= numberOfChunks) throw error(s"Unexpected chunk $n, the file has $numberOfChunks chunks")
        if (n != next) throw error(s"Could not find chunk $next, the next one is $n")
        val data     = document.getBinary("data").getData
        val expected = if (next + 1 == numberOfChunks) file.length - next * chunkSize else chunkSize
        if (data.length != expected) throw error(s"Chunk $n has ${data.length} bytes instead of $expected")
        ByteBuffer.wrap(data)
      }

      override def onError(e: Throwable): Unit = fail(e)

      override def onComplete(): Unit =
        if (next < numberOfChunks) fail(error(s"Could not find chunk $next, the file has $numberOfChunks chunks")) else complete()
    }
  }
}

private[gridfs] object GridFSChunkedDownload {

  /** A response has at most `chunksPerBatch` chunks and not more bytes than that number of chunks of the default size (256 KiB), but at least one chunk. */
  def batchSizeFor(chunksPerBatch: Int, chunkSizeBytes: Int): Int =
    math.max(1L, math.min(chunksPerBatch.toLong, chunksPerBatch.toLong * Base.DefaultChunkSize / math.max(1, chunkSizeBytes))).toInt
}
