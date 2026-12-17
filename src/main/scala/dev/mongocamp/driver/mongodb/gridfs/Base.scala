package dev.mongocamp.driver.mongodb.gridfs

import better.files.File
import com.mongodb.client.gridfs.model.GridFSUploadOptions
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.Converter
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.gridfs.GridFSBucket
import org.mongodb.scala.gridfs.GridFSDownloadObservable
import org.mongodb.scala.Document
import org.mongodb.scala.Observable
import org.mongodb.scala.ReadConcern
import org.mongodb.scala.ReadPreference
import org.mongodb.scala.WriteConcern
import scala.concurrent.duration.Duration
import scala.concurrent.Await

object Base {
  val DefaultChunkSize: Int = 1024 * 256

  /** Wait time of the download overloads without `maxWait`: unlimited, as before 3.4.0. */
  private[mongodb] val DownloadDefaultMaxWait: Duration = Duration.Inf
}

abstract class Base extends LazyLogging {

  protected def gridfsBucket: GridFSBucket

  def createMetadataKey(key: String): String = {
    var metadataKey = key
    if (!metadataKey.startsWith("metadata")) {
      metadataKey = "%s.%s".format("metadata", key)
    }
    metadataKey
  }

  def drop(): Observable[Unit] = gridfsBucket.drop()

  def bucketName: String = gridfsBucket.bucketName

  def chunkSizeBytes: Int = gridfsBucket.chunkSizeBytes

  def writeConcern: WriteConcern = gridfsBucket.writeConcern

  def readPreference: ReadPreference = gridfsBucket.readPreference

  def readConcern: ReadConcern = gridfsBucket.readConcern

  def upload(fileName: String, source: Observable[ByteBuffer], metadata: AnyRef = Document(), chunkSizeBytes: Int = Base.DefaultChunkSize): Observable[ObjectId] = {
    val metadataDocument = {
      metadata match {
        case document: Document => document
        case _                  => Converter.toDocument(metadata)
      }
    }
    val options: GridFSUploadOptions = new GridFSUploadOptions().chunkSizeBytes(chunkSizeBytes).metadata(metadataDocument)
    gridfsBucket.uploadFromObservable(fileName, source, options)
  }

  def uploadFile(fileName: String, file: File, metadata: AnyRef = Document(), chunkSizeBytes: Int = Base.DefaultChunkSize): Observable[ObjectId] = {
    upload(fileName, GridFSStreamObservable(() => file.newInputStream, chunkSizeBytes), metadata, chunkSizeBytes)
  }

  def download(oid: ObjectId): GridFSDownloadObservable = gridfsBucket.downloadToObservable(oid)

  def download(id: ObjectId, file: File): GridFSStreamObserver = download(id, file.newOutputStream)

  def downloadFileResult(id: ObjectId, file: File): Long = downloadFileResult(id, file, Base.DownloadDefaultMaxWait)

  def downloadFileResult(id: ObjectId, file: File, maxWait: Duration): Long = streamObserverResult(download(id, file), maxWait)

  def download(oid: ObjectId, outputStream: OutputStream): GridFSStreamObserver = {
    val observable: GridFSDownloadObservable = gridfsBucket.downloadToObservable(oid)
    val observer                             = GridFSStreamObserver(outputStream)
    observable.subscribe(observer)
    observer
  }

  def downloadStreamResult(id: ObjectId, outputStream: OutputStream): Long = downloadStreamResult(id, outputStream, Base.DownloadDefaultMaxWait)

  def downloadStreamResult(id: ObjectId, outputStream: OutputStream, maxWait: Duration): Long =
    streamObserverResult(download(id, outputStream), maxWait)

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
