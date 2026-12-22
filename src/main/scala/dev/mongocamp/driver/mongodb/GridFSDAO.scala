package dev.mongocamp.driver.mongodb

import dev.mongocamp.driver.mongodb.database.ChangeObserver
import dev.mongocamp.driver.mongodb.database.CollectionStatus
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.gridfs.Metadata
import org.bson.types.ObjectId
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.gridfs.GridFSBucket
import org.mongodb.scala.gridfs.GridFSFile
import org.mongodb.scala.model.CountOptions
import org.mongodb.scala.Document
import org.mongodb.scala.Observable
import org.mongodb.scala.ReadConcern
import org.mongodb.scala.ReadPreference
import org.mongodb.scala.SingleObservable
import org.mongodb.scala.WriteConcern

abstract class GridFSDAO(provider: DatabaseProvider, bucketName: String) extends Metadata(provider, bucketName) {

  // the settings of the with* methods, applied to the bucket of the current database of the provider on every use
  @volatile private var readConcernSetting: Option[ReadConcern]       = None
  @volatile private var writeConcernSetting: Option[WriteConcern]     = None
  @volatile private var chunkSizeBytesSetting: Option[Int]            = None
  @volatile private var readPreferenceSetting: Option[ReadPreference] = None

  /** The bucket on the current database of the provider, so it stays valid after `provider.closeClient()`. */
  protected def bucket: GridFSBucket = {
    val base         = provider.bucket(bucketName)
    val withRead     = readConcernSetting.fold(base)(base.withReadConcern)
    val withWrite    = writeConcernSetting.fold(withRead)(withRead.withWriteConcern)
    // the library default is 256 KiB, not the 255 KiB of the MongoDB driver
    val withChunk    = withWrite.withChunkSizeBytes(chunkSizeBytesSetting.getOrElse(gridfs.Base.DefaultChunkSize))
    readPreferenceSetting.fold(withChunk)(withChunk.withReadPreference)
  }

  protected def databaseName: String = provider.guessDatabaseName(bucketName)

  def addChangeObserver(observer: ChangeObserver[Document]): ChangeObserver[Document] = {
    Files.addChangeObserver(observer: ChangeObserver[Document])
  }

  def fileCollectionStatus: Observable[CollectionStatus] = Files.collectionStatus

  def chunkCollectionStats: Observable[CollectionStatus] = Chunks.collectionStatus

  protected def gridfsBucket: GridFSBucket = bucket

  def count(filter: Bson = Document(), options: CountOptions = CountOptions()): Observable[Long] = Files.count(filter, options)

  def createMetadataIndex(key: String, sortAscending: Boolean = true): SingleObservable[String] = {
    Files.createIndexForField(createMetadataKey(key), sortAscending)
  }

  def dropIndexForName(name: String): SingleObservable[Unit] = Files.dropIndexForName(name)

  def renameFile(id: ObjectId, newFilename: String): Observable[Unit] = gridfsBucket.rename(id, newFilename)

  def renameFile(file: GridFSFile, newFilename: String): Observable[Unit] = gridfsBucket.rename(file.getId, newFilename)

  def withReadConcern(readConcern: ReadConcern): Unit = {
    readConcernSetting = Some(readConcern)
  }

  def withWriteConcern(writeConcern: WriteConcern): Unit = {
    writeConcernSetting = Some(writeConcern)
  }

  def withChunkSizeBytes(chunkSizeBytes: Int): Unit = {
    chunkSizeBytesSetting = Some(chunkSizeBytes)
  }

  def withReadPreference(readPreference: ReadPreference): Unit = {
    readPreferenceSetting = Some(readPreference)
  }

  override def toString: String = "%s:%s@%s, %s".format(databaseName, bucketName, provider.config, super.toString)

}
