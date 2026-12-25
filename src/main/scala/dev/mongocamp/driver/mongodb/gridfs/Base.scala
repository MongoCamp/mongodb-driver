package dev.mongocamp.driver.mongodb.gridfs

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.Converter
import java.io.OutputStream
import java.nio.file.Files
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.gridfs.GridFSBucket
import org.mongodb.scala.gridfs.GridFSDownloadObservable
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.Document
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.Observable
import org.mongodb.scala.ReadConcern
import org.mongodb.scala.ReadPreference
import org.mongodb.scala.WriteConcern
import scala.concurrent.duration.Duration
import scala.concurrent.Await

object Base {

  /** 255 KiB, the default of MongoDB. The chunks of a response or an insert then fit with their other fields into a network buffer of the driver, whose size is
    * a power of two. With 256 KiB the buffer has to be twice as large.
    */
  val DefaultChunkSize: Int = 255 * 1024

  /** Chunks per response of the database for downloads without `chunksPerBatch`: about 1 MB with the default chunk size. */
  val DefaultDownloadChunksPerBatch: Int = 4

  /** Wait time of the download overloads without `maxWait`: unlimited, as in 3.3.7. */
  private[mongodb] val DownloadDefaultMaxWait: Duration = Duration.Inf
}

abstract class Base extends LazyLogging {

  protected def gridfsBucket: GridFSBucket

  /** The collection `<bucket>.files`, without the settings of the bucket. Needed for uploads, implemented by [[Metadata]]. */
  protected[gridfs] def filesCollection: MongoCollection[Document] =
    throw new UnsupportedOperationException("filesCollection must be implemented for uploads")

  /** The collection `<bucket>.chunks`, without the settings of the bucket. Needed for uploads and downloads, implemented by [[Metadata]]. */
  protected[gridfs] def chunksCollection: MongoCollection[Document] =
    throw new UnsupportedOperationException("chunksCollection must be implemented for uploads and downloads")

  def createMetadataKey(key: String): String = {
    if (key == "metadata" || key.startsWith("metadata.")) key else "%s.%s".format("metadata", key)
  }

  def drop(): Observable[Unit] = gridfsBucket.drop()

  def bucketName: String = gridfsBucket.bucketName

  def chunkSizeBytes: Int = gridfsBucket.chunkSizeBytes

  def writeConcern: WriteConcern = gridfsBucket.writeConcern

  def readPreference: ReadPreference = gridfsBucket.readPreference

  def readConcern: ReadConcern = gridfsBucket.readConcern

  /** Uploads the source in steps: about 2 MB (8 chunks with the default chunk size) are read and stored, then the source is asked for more. All uploads
    * together hold at most one eighth of the heap (system property `dev.mongocamp.mongodb.gridfs.uploadMemoryBytes`). The file is visible when it is complete,
    * a failed or cancelled upload removes its chunks.
    */
  def upload(
    fileName: String,
    source: Observable[ByteBuffer],
    metadata: AnyRef = Document(),
    chunkSizeBytes: Int = gridfsBucket.chunkSizeBytes
  ): Observable[ObjectId] = upload(fileName, GridFSChunkedUpload.BufferSource(source), metadata, chunkSizeBytes)

  /** Uploads a file in the steps described at `upload`. The memory of a step is reserved at once and its chunks are read by one task, which is faster than an
    * upload of an `Observable`. The file is opened by the first request of a subscriber. Its size is only used to reserve no more memory than needed: a file
    * that changes during the upload is stored with the content and the length that were read.
    */
  def uploadFile(fileName: String, file: File, metadata: AnyRef = Document(), chunkSizeBytes: Int = gridfsBucket.chunkSizeBytes): Observable[ObjectId] =
    upload(fileName, GridFSChunkedUpload.FileSource(() => file.newInputStream, () => Files.size(file.path)), metadata, chunkSizeBytes)

  private def upload(fileName: String, source: GridFSChunkedUpload.Source, metadata: AnyRef, chunkSizeBytes: Int): Observable[ObjectId] = {
    require(fileName != null, "fileName must not be null")
    require(chunkSizeBytes > 0, "chunkSizeBytes must be positive, was " + chunkSizeBytes)
    val metadataDocument = {
      metadata match {
        case document: Document => document
        case _                  => Converter.toDocument(metadata)
      }
    }
    val concern = gridfsBucket.writeConcern
    new GridFSChunkedUpload(
      filesCollection.withWriteConcern(concern),
      chunksCollection.withWriteConcern(concern),
      fileName,
      source,
      metadataDocument,
      chunkSizeBytes,
      GridFSUploadBudget.Shared
    )
  }

  /** The driver sends up to 16 MB of chunks per response of the database, which a slow subscriber keeps in memory. */
  @deprecated("use downloadToObservable, which needs less memory", "4.0.2")
  def download(oid: ObjectId): GridFSDownloadObservable = gridfsBucket.downloadToObservable(oid)

  /** Downloads the file chunk by chunk, on demand of the subscriber. A missing or damaged chunk ends the download with a `MongoGridFSException`.
    *
    * @param chunksPerBatch
    *   chunks per response of the database: more chunks need more memory and fewer round trips, which can help for files with a small chunk size. For chunks
    *   larger than 255 KiB the number is reduced, so that a response has at most `chunksPerBatch` * 255 KiB, but at least one chunk.
    */
  def downloadToObservable(oid: ObjectId, chunksPerBatch: Int = Base.DefaultDownloadChunksPerBatch): Observable[ByteBuffer] =
    downloadToObservable(oid, None, chunksPerBatch)

  /** Downloads a file whose length and chunk size are already known, without a query of `<bucket>.files`.
    *
    * Every chunk is still checked, so a deleted file or a wrong length or chunk size ends the download with a `MongoGridFSException` (there is no second try
    * with the stored values, because the subscriber can already have data). Only an empty file is not checked: with a length of 0 nothing is queried, so it is
    * not noticed when that file was deleted.
    */
  def downloadToObservable(file: GridFSFileInfo): Observable[ByteBuffer] = downloadToObservable(file, Base.DefaultDownloadChunksPerBatch)

  /** Like `downloadToObservable(file)` with `chunksPerBatch` chunks per response of the database. */
  def downloadToObservable(file: GridFSFileInfo, chunksPerBatch: Int): Observable[ByteBuffer] = downloadToObservable(file.id, Some(file), chunksPerBatch)

  /** Downloads a file whose length and chunk size may be known: `Some` works like `downloadToObservable(file)`, `None` loads them from `<bucket>.files`. Throws
    * an `IllegalArgumentException` when `file` belongs to another id.
    */
  def downloadToObservable(oid: ObjectId, file: Option[GridFSFileInfo], chunksPerBatch: Int): Observable[ByteBuffer] = {
    file.foreach(
      info => require(info.id == oid, s"the file info belongs to ${info.id}, not to $oid")
    )
    val bucket = gridfsBucket
    val chunks = chunksCollection.withReadPreference(bucket.readPreference).withReadConcern(bucket.readConcern)
    new GridFSChunkedDownload(oid, file, bucket.find(equal("_id", oid)).first(), chunks, chunksPerBatch)
  }

  def download(id: ObjectId, file: File): GridFSStreamObserver = download(id, file, Base.DefaultDownloadChunksPerBatch)

  def download(id: ObjectId, file: File, chunksPerBatch: Int): GridFSStreamObserver = {
    // checks the parameters before the file is overwritten
    val observable = downloadToObservable(id, chunksPerBatch)
    writeTo(observable, file.newOutputStream)
  }

  def download(info: GridFSFileInfo, file: File): GridFSStreamObserver = download(info, file, Base.DefaultDownloadChunksPerBatch)

  def download(info: GridFSFileInfo, file: File, chunksPerBatch: Int): GridFSStreamObserver = {
    // checks the parameters before the file is overwritten
    val observable = downloadToObservable(info, chunksPerBatch)
    writeTo(observable, file.newOutputStream)
  }

  def downloadFileResult(id: ObjectId, file: File): Long = downloadFileResult(id, file, Base.DownloadDefaultMaxWait)

  def downloadFileResult(id: ObjectId, file: File, maxWait: Duration): Long = downloadFileResult(id, file, maxWait, Base.DefaultDownloadChunksPerBatch)

  def downloadFileResult(id: ObjectId, file: File, maxWait: Duration, chunksPerBatch: Int): Long =
    streamObserverResult(download(id, file, chunksPerBatch), maxWait)

  def downloadFileResult(info: GridFSFileInfo, file: File): Long = downloadFileResult(info, file, Base.DownloadDefaultMaxWait)

  def downloadFileResult(info: GridFSFileInfo, file: File, maxWait: Duration): Long =
    downloadFileResult(info, file, maxWait, Base.DefaultDownloadChunksPerBatch)

  def downloadFileResult(info: GridFSFileInfo, file: File, maxWait: Duration, chunksPerBatch: Int): Long =
    streamObserverResult(download(info, file, chunksPerBatch), maxWait)

  def download(oid: ObjectId, outputStream: OutputStream): GridFSStreamObserver = download(oid, outputStream, Base.DefaultDownloadChunksPerBatch)

  def download(oid: ObjectId, outputStream: OutputStream, chunksPerBatch: Int): GridFSStreamObserver =
    writeTo(downloadToObservable(oid, chunksPerBatch), outputStream)

  def download(info: GridFSFileInfo, outputStream: OutputStream): GridFSStreamObserver = download(info, outputStream, Base.DefaultDownloadChunksPerBatch)

  def download(info: GridFSFileInfo, outputStream: OutputStream, chunksPerBatch: Int): GridFSStreamObserver =
    writeTo(downloadToObservable(info, chunksPerBatch), outputStream)

  private def writeTo(observable: Observable[ByteBuffer], outputStream: OutputStream): GridFSStreamObserver = {
    val observer = GridFSStreamObserver(outputStream)
    observable.subscribe(observer)
    observer
  }

  def downloadStreamResult(id: ObjectId, outputStream: OutputStream): Long = downloadStreamResult(id, outputStream, Base.DownloadDefaultMaxWait)

  def downloadStreamResult(id: ObjectId, outputStream: OutputStream, maxWait: Duration): Long =
    downloadStreamResult(id, outputStream, maxWait, Base.DefaultDownloadChunksPerBatch)

  def downloadStreamResult(id: ObjectId, outputStream: OutputStream, maxWait: Duration, chunksPerBatch: Int): Long =
    streamObserverResult(download(id, outputStream, chunksPerBatch), maxWait)

  def downloadStreamResult(info: GridFSFileInfo, outputStream: OutputStream): Long = downloadStreamResult(info, outputStream, Base.DownloadDefaultMaxWait)

  def downloadStreamResult(info: GridFSFileInfo, outputStream: OutputStream, maxWait: Duration): Long =
    downloadStreamResult(info, outputStream, maxWait, Base.DefaultDownloadChunksPerBatch)

  def downloadStreamResult(info: GridFSFileInfo, outputStream: OutputStream, maxWait: Duration, chunksPerBatch: Int): Long =
    streamObserverResult(download(info, outputStream, chunksPerBatch), maxWait)

  private[mongodb] def streamObserverResult(observer: GridFSStreamObserver, maxWait: Duration = Base.DownloadDefaultMaxWait): Long =
    try Await.result(observer.done, maxWait)
    catch {
      case e: TimeoutException =>
        // stop writing into the OutputStream of the caller
        observer.cancel()
        throw e
      case e: InterruptedException =>
        observer.cancel()
        Thread.currentThread.interrupt()
        throw e
    }

}
