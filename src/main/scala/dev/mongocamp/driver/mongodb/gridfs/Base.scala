package dev.mongocamp.driver.mongodb.gridfs

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.Converter
import java.io.OutputStream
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
  val DefaultChunkSize: Int = 1024 * 256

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
  ): Observable[ObjectId] = {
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
      chunkSizeBytes
    )
  }

  def uploadFile(fileName: String, file: File, metadata: AnyRef = Document(), chunkSizeBytes: Int = gridfsBucket.chunkSizeBytes): Observable[ObjectId] = {
    upload(fileName, GridFSStreamObservable(() => file.newInputStream, chunkSizeBytes), metadata, chunkSizeBytes)
  }

  /** The driver sends up to 16 MB of chunks per response of the database, which a slow subscriber keeps in memory. */
  @deprecated("use downloadToObservable, which needs less memory", "4.0.2")
  def download(oid: ObjectId): GridFSDownloadObservable = gridfsBucket.downloadToObservable(oid)

  /** Downloads the file chunk by chunk, on demand of the subscriber. A missing or damaged chunk ends the download with a `MongoGridFSException`.
    *
    * @param chunksPerBatch
    *   chunks per response of the database: more chunks need more memory and fewer round trips, which can help for files with a small chunk size. For chunks
    *   larger than 256 KiB the number is reduced, so that a response has at most `chunksPerBatch` * 256 KiB, but at least one chunk.
    */
  def downloadToObservable(oid: ObjectId, chunksPerBatch: Int = Base.DefaultDownloadChunksPerBatch): Observable[ByteBuffer] = {
    val bucket = gridfsBucket
    val chunks = chunksCollection.withReadPreference(bucket.readPreference).withReadConcern(bucket.readConcern)
    new GridFSChunkedDownload(oid, bucket.find(equal("_id", oid)).first(), chunks, chunksPerBatch)
  }

  def download(id: ObjectId, file: File): GridFSStreamObserver = download(id, file, Base.DefaultDownloadChunksPerBatch)

  def download(id: ObjectId, file: File, chunksPerBatch: Int): GridFSStreamObserver = {
    // checks the parameters before the file is overwritten
    val observable = downloadToObservable(id, chunksPerBatch)
    writeTo(observable, file.newOutputStream)
  }

  def downloadFileResult(id: ObjectId, file: File): Long = downloadFileResult(id, file, Base.DownloadDefaultMaxWait)

  def downloadFileResult(id: ObjectId, file: File, maxWait: Duration): Long = downloadFileResult(id, file, maxWait, Base.DefaultDownloadChunksPerBatch)

  def downloadFileResult(id: ObjectId, file: File, maxWait: Duration, chunksPerBatch: Int): Long =
    streamObserverResult(download(id, file, chunksPerBatch), maxWait)

  def download(oid: ObjectId, outputStream: OutputStream): GridFSStreamObserver = download(oid, outputStream, Base.DefaultDownloadChunksPerBatch)

  def download(oid: ObjectId, outputStream: OutputStream, chunksPerBatch: Int): GridFSStreamObserver =
    writeTo(downloadToObservable(oid, chunksPerBatch), outputStream)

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
