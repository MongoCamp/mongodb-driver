package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CancellationException
import java.util.Date
import org.mongodb.scala.bson.BsonBinary
import org.mongodb.scala.bson.BsonDateTime
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonObjectId
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.model.Projections
import org.mongodb.scala.result.DeleteResult
import org.mongodb.scala.Document
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.Observable
import org.mongodb.scala.ObservableFuture
import org.mongodb.scala.Observer
import org.mongodb.scala.ReadPreference
import org.mongodb.scala.SingleObservable
import org.mongodb.scala.SingleObservableFuture
import org.mongodb.scala.Subscription
import scala.concurrent.ExecutionContext
import scala.concurrent.ExecutionException
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal
import scala.util.Failure
import scala.util.Success

/** Uploads a source to GridFS in steps: a batch of chunks (about 2 MB) is read and stored with one `insertMany`, the source is asked for more only after that.
  * The upload of the MongoDB Java driver reads the source without waiting for the database, so it can hold the whole file in memory.
  *
  * The chunks of all uploads together are limited by the `budget`. An upload that gets no memory for a further chunk stores the chunks it already has, so it
  * never waits for memory while it holds some.
  *
  * The document in the files collection is written last, a file is visible only when it is complete. When the upload fails or is cancelled, the write in flight
  * ends first and the chunks are deleted afterwards. The error is signalled after that cleanup; a failure of the cleanup is logged and added to it as
  * suppressed exception.
  *
  * A file is read by a [[GridFSFileReader]] in whole steps: the memory of a step is reserved at once, its chunks are read by one task and stored with one
  * `insertMany`. Other sources reserve chunk by chunk, so a slow one does not hold the memory of a whole step while it waits for data.
  *
  * The upload starts with the first request of a subscriber, every subscription uploads a file with its own id. The signals are sent on the shared I/O pool
  * ([[GridFSIo]]).
  */
private[gridfs] class GridFSChunkedUpload(
  files: MongoCollection[Document],
  chunks: MongoCollection[Document],
  fileName: String,
  source: GridFSChunkedUpload.Source,
  metadata: Document,
  chunkSizeBytes: Int,
  budget: GridFSUploadBudget
) extends Observable[ObjectId]
    with LazyLogging {

  def this(
    files: MongoCollection[Document],
    chunks: MongoCollection[Document],
    fileName: String,
    source: Observable[ByteBuffer],
    metadata: Document,
    chunkSizeBytes: Int,
    budget: GridFSUploadBudget
  ) = this(files, chunks, fileName, GridFSChunkedUpload.BufferSource(source), metadata, chunkSizeBytes, budget)

  import GridFSChunkedUpload._

  private val chunksPerInsert = chunksPerInsertFor(chunkSizeBytes)

  override def subscribe(observer: Observer[? >: ObjectId]): Unit = {
    val upload = new Upload(observer)
    observer.onSubscribe(upload)
    // no signal before onSubscribe has returned (reactive streams 1.3)
    upload.subscribed.trySuccess(())
  }

  private class Upload(observer: Observer[? >: ObjectId]) extends Subscription {
    // not the pool of the driver: the source and the observer may block
    implicit private val executionContext: ExecutionContext = ExecutionContext.fromExecutor(GridFSIo.Executor)

    val subscribed = Promise[Unit]()

    private val id      = new ObjectId()
    private val batches = source match {
      case BufferSource(buffers)  => new BufferBatches(new GridFSChunkReader(buffers, chunkSizeBytes))
      case FileSource(open, size) => new FileBatches(new GridFSFileReader(open, size, chunkSizeBytes))
    }
    private val started   = new AtomicBoolean(false)
    private val cancelled = new AtomicBoolean(false)
    // null while the upload runs, then Completed or the error that aborted it
    private val outcome = new AtomicReference[AnyRef](null)
    // chunks reserved in the budget
    private val reserved = new AtomicInteger(0)
    // set before the write starts, a write that failed can have stored something
    @volatile private var chunksWritten = false
    @volatile private var fileWritten   = false

    override def request(n: Long): Unit = {
      if (n <= 0) abort(new IllegalArgumentException("3.9 Rule violation: request must be positive, was " + n))
      if (!cancelled.get() && started.compareAndSet(false, true)) run()
    }

    override def unsubscribe(): Unit = {
      cancelled.set(true)
      abort(new CancellationException("The upload was cancelled"))
    }

    override def isUnsubscribed: Boolean = cancelled.get()

    private def abort(t: Throwable): Unit =
      if (outcome.compareAndSet(null, t)) batches.cancel(t)

    private def checkActive(): Unit = outcome.get() match {
      case t: Throwable => throw t
      case _            => ()
    }

    private def run(): Unit =
      subscribed.future
        .flatMap(
          _ => upload()
        )
        .transformWith {
          case Success(_) if outcome.compareAndSet(null, Completed) => Future.unit
          case Success(_)                                           => cleanup(outcome.get().asInstanceOf[Throwable])
          case Failure(t)                                           => cleanup(unboxed(t))
        }
        .onComplete {
          case Success(_) => signalResult()
          case Failure(t) => signalError(unboxed(t))
        }

    private def upload(): Future[Unit] = {
      checkActive()
      batches.start()
      for {
        _      <- ensureIndexes()
        length <- writeChunks(0, 0L)
        _      <- writeFile(length)
      } yield ()
    }

    private def writeChunks(index: Int, length: Long): Future[Long] =
      batches.next().flatMap {
        case (batch, last) =>
          insertChunks(batch, index).flatMap {
            _ =>
              release(batch.size)
              val newLength = length + batch.map(_.length.toLong).sum
              if (last) Future.successful(newLength) else writeChunks(index + batch.size, newLength)
          }
      }

    /** Reads the source in batches. The memory of the chunks of a batch stays reserved until the batch is stored. */
    sealed private trait Batches {
      def start(): Unit

      /** The chunks of the next insert and whether the source has ended. */
      def next(): Future[(Vector[Array[Byte]], Boolean)]

      /** Stops the reading with the error, does not block. */
      def cancel(t: Throwable): Unit

      /** Called after a failure when nothing is in flight any more. */
      def close(): Unit
    }

    private class BufferBatches(reader: GridFSChunkReader) extends Batches {
      // before the first database call: a stream that belongs to the source is closed also when that call fails
      override def start(): Unit = reader.start()

      override def next(): Future[(Vector[Array[Byte]], Boolean)] = readBatch(Vector.empty)

      override def cancel(t: Throwable): Unit = reader.cancel(t)

      override def close(): Unit = ()

      private def readBatch(batch: Vector[Array[Byte]]): Future[(Vector[Array[Byte]], Boolean)] =
        if (batch.size == chunksPerInsert) Future.successful((batch, false))
        else if (budget.tryAcquire(chunkSizeBytes)) readChunk(batch)
        else if (batch.nonEmpty) Future.successful((batch, false))
        else
          budget
            .acquire(chunkSizeBytes)
            .flatMap(
              _ => readChunk(batch)
            )

      private def readChunk(batch: Vector[Array[Byte]]): Future[(Vector[Array[Byte]], Boolean)] = {
        reserved.incrementAndGet()
        reader.nextChunk().flatMap {
          case Some(chunk) if chunk.length == chunkSizeBytes => readBatch(batch :+ chunk)
          case Some(chunk)                                   => Future.successful((batch :+ chunk, true))
          case None                                          =>
            release(1)
            Future.successful((batch, true))
        }
      }
    }

    private class FileBatches(reader: GridFSFileReader) extends Batches {
      // more chunks than the whole budget can never be reserved
      private val maxChunks = math.max(1L, math.min(chunksPerInsert.toLong, budget.totalBytes / chunkSizeBytes))

      // the file is opened by the first read
      override def start(): Unit = ()

      // the previous batch is stored and given back, so nothing is reserved while this one waits for memory
      override def next(): Future[(Vector[Array[Byte]], Boolean)] = {
        val remaining = reader.remainingBytes()
        val count     = math.max(1L, math.min(maxChunks, remaining / chunkSizeBytes + (if (remaining % chunkSizeBytes == 0) 0 else 1))).toInt
        budget.acquire(count.toLong * chunkSizeBytes).flatMap {
          _ =>
            reserved.addAndGet(count)
            // also a fatal error (e.g. no memory for the chunks) ends the upload, a Future would swallow it
            try {
              val (batch, last) = reader.nextChunks(count)
              release(count - batch.size)
              Future.successful((batch, last))
            }
            catch {
              case t: Throwable => Future.failed(t)
            }
        }
      }

      // the close can block and also ends a read that is blocked, so it is a task of its own
      override def cancel(t: Throwable): Unit = {
        reader.cancel(t)
        executionContext.execute(
          () => reader.close()
        )
      }

      override def close(): Unit = reader.close()
    }

    private def release(count: Int): Unit = {
      reserved.addAndGet(-count)
      budget.release(chunkSizeBytes, count)
    }

    private def insertChunks(batch: Vector[Array[Byte]], index: Int): Future[Unit] =
      if (batch.isEmpty) Future.unit
      else {
        checkActive()
        chunksWritten = true
        val documents = batch.zipWithIndex.map {
          case (data, i) => Document("_id" -> BsonObjectId(), "files_id" -> BsonObjectId(id), "n" -> BsonInt32(index + i), "data" -> BsonBinary(data))
        }
        chunks
          .insertMany(documents)
          .toFuture()
          .map(
            _ => ()
          )
      }

    private def writeFile(length: Long): Future[Unit] = {
      checkActive()
      fileWritten = true
      val file = Document(
        "_id"        -> BsonObjectId(id),
        "filename"   -> BsonString(fileName),
        "length"     -> BsonInt64(length),
        "chunkSize"  -> BsonInt32(chunkSizeBytes),
        "uploadDate" -> BsonDateTime(new Date()),
        "metadata"   -> metadata.toBsonDocument
      )
      files
        .insertOne(file)
        .toFuture()
        .map(
          _ => ()
        )
    }

    // like the MongoDB driver: the indexes are only checked while the bucket has no file
    private def ensureIndexes(): Future[Unit] =
      files.withReadPreference(ReadPreference.primary()).find().projection(Projections.include("_id")).first().headOption().flatMap {
        case Some(_) => Future.unit
        case None    =>
          for {
            _ <- ensureIndex(files, List("filename", "uploadDate"), unique = false)
            _ <- ensureIndex(chunks, List("files_id", "n"), unique = true)
          } yield ()
      }

    private def ensureIndex(collection: MongoCollection[Document], keys: List[String], unique: Boolean): Future[Unit] =
      collection.withReadPreference(ReadPreference.primary()).listIndexes[Document]().toFuture().flatMap {
        indexes =>
          if (indexes.exists(hasKeys(_, keys))) Future.unit
          else
            collection
              .createIndex(Document(keys.map(_ -> BsonInt32(1))), IndexOptions().unique(unique))
              .toFuture()
              .map(
                _ => ()
              )
      }

    // removes everything that is stored (nothing is in flight any more) and fails with the error
    private def cleanup(error: Throwable): Future[Unit] = {
      batches.cancel(error)
      batches.close()
      release(reserved.get())
      for {
        // the insert of the file can have succeeded although it was reported as failed
        _ <- if (fileWritten) deleted(files.deleteOne(equal("_id", id)), error) else Future.unit
        _ <- if (chunksWritten) deleted(chunks.deleteMany(equal("files_id", id)), error) else Future.unit
        _ <- Future.failed[Unit](error)
      } yield ()
    }

    private def deleted(delete: => SingleObservable[DeleteResult], error: Throwable): Future[Unit] =
      // a call that throws (e.g. the client is closed) must not hide the error either
      Future.unit
        .flatMap(
          _ => delete.toFuture()
        )
        .map(
          _ => ()
        )
        .recover {
          case NonFatal(t) =>
            logger.warn(s"The failed upload $id of $fileName could not be removed completely: ${t.getMessage}", t)
            if (t ne error) error.addSuppressed(t)
        }

    private def signalResult(): Unit =
      try {
        if (!cancelled.get()) observer.onNext(id)
        if (!cancelled.get()) observer.onComplete()
      }
      catch {
        case NonFatal(t) => logger.error("subscriber failed: " + t.getMessage, t)
      }

    private def signalError(t: Throwable): Unit =
      if (!cancelled.get()) {
        try observer.onError(t)
        catch {
          case NonFatal(e) => logger.error("subscriber failed in onError: " + e.getMessage, e)
        }
      }
  }
}

private[gridfs] object GridFSChunkedUpload {

  /** Bytes of one insert: 8 chunks of the usual 255 or 256 KiB. */
  val BytesPerInsert: Int             = 2 * 1024 * 1024
  private val MaxChunksPerInsert: Int = 1000

  private object Completed

  sealed private[gridfs] trait Source

  /** Buffers of any size, read on demand. */
  private[gridfs] case class BufferSource(buffers: Observable[ByteBuffer]) extends Source

  /** A file, `open` is called once per upload and `size` returns its current size. */
  private[gridfs] case class FileSource(open: () => InputStream, size: () => Long) extends Source

  def chunksPerInsertFor(chunkSizeBytes: Int): Int = math.max(1, math.min(MaxChunksPerInsert, BytesPerInsert / chunkSizeBytes))

  // the order of the keys matters, the direction can be stored as any number type
  private def hasKeys(index: Document, keys: List[String]): Boolean =
    index.toBsonDocument
      .getDocument("key")
      .asScala
      .toList
      .map {
        case (name, direction) => (name, if (direction.isNumber) direction.asNumber().intValue() else 0)
      } == keys.map((_, 1))

  // a Future boxes errors that are no exceptions
  private def unboxed(t: Throwable): Throwable = t match {
    case e: ExecutionException if e.getCause.isInstanceOf[Error] || e.getCause.isInstanceOf[InterruptedException] => e.getCause
    case _                                                                                                        => t
  }
}
