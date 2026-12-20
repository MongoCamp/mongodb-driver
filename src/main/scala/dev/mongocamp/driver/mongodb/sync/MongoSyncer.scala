package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import io.circe.HCursor
import scala.jdk.CollectionConverters._

case class MongoSyncer(sourceConfig: MongoConfig, targetConfig: MongoConfig, syncOperations: List[MongoSyncOperation] = List()) {

  // reads the exception from the object form ({"message": ..., "className": ...}) or from a plain string, a missing or null message stays missing
  private def readException(c: HCursor): StoredSyncException = {
    val message   = c.downField("message").as[Option[String]].toOption.flatten.orElse(c.as[String].toOption)
    val className = c.downField("className").as[Option[String]].toOption.flatten
    new StoredSyncException(className, message)
  }

  implicit private lazy val ThrowableFormat: io.circe.Decoder[Throwable] =
    (c: HCursor) => Right(readException(c))

  implicit private lazy val ExceptionFormat: io.circe.Decoder[Exception] =
    (c: HCursor) => Right(readException(c))

  // todo: check if this is correct
//  private val registry     = fromProviders(classOf[MongoSyncResult])
  private val operationMap = new java.util.concurrent.ConcurrentHashMap[String, MongoSyncOperation]().asScala

  val source: DatabaseProvider = DatabaseProvider(sourceConfig)
  val target: DatabaseProvider = DatabaseProvider(targetConfig)

  object MongoSyncResultDAO extends MongoDAO[MongoSyncResult](source, MongoSyncOperation.SyncLogTableName)

  private val terminatedFlag = new java.util.concurrent.atomic.AtomicBoolean(false)

  def terminated: Boolean = terminatedFlag.get()

  syncOperations.foreach(
    operation => addOperation(operation)
  )

  def addOperation(operation: MongoSyncOperation): Option[MongoSyncOperation] =
    operationMap.put(operation.collectionName, operation)

  def sync(collectionName: String): List[MongoSyncResult] = {
    if (terminated)
      throw MongoSyncException("MongoSyncer already terminated")

    val result = operationMap
      .get(collectionName)
      .map(
        op => op.excecute(source, target)
      )
      .getOrElse(List(MongoSyncResult(collectionName)))

    if (MongoSyncOperation.WriteSyncLogOnMaster)
      MongoSyncResultDAO.insertMany(result).results()
    result
  }

  def syncAll(): List[MongoSyncResult] = operationMap.keys
    .flatMap(
      key => sync(key)
    )
    .toList

  def terminate(): Unit = {
    source.closeClient()
    target.closeClient()
    terminatedFlag.set(true)
  }

}

object MongoSyncer {

  def fromPath(sourceConfigPath: String, targetConfigPath: String): MongoSyncer = {
    val sourceConfig = MongoConfig.fromPath(sourceConfigPath)
    val targetConfig = MongoConfig.fromPath(targetConfigPath)
    MongoSyncer(sourceConfig, targetConfig)
  }
}
