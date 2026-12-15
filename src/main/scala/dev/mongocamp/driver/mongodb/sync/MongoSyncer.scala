package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import io.circe.HCursor
import scala.collection.mutable

case class MongoSyncer(sourceConfig: MongoConfig, targetConfig: MongoConfig, syncOperations: List[MongoSyncOperation] = List()) {

  // reads the message from the object form ({"message": ...}) or from a plain string, a missing or null message gives an empty message
  private def readMessage(c: HCursor): String =
    c.downField("message")
      .as[Option[String]]
      .toOption
      .flatten
      .orElse(c.as[String].toOption)
      .getOrElse("")

  implicit private lazy val ThrowableFormat: io.circe.Decoder[Throwable] =
    (c: HCursor) => Right(MongoSyncException(readMessage(c)))

  implicit private lazy val ExceptionFormat: io.circe.Decoder[Exception] =
    (c: HCursor) => Right(new Exception(readMessage(c)))

  // todo: check if this is correct
//  private val registry     = fromProviders(classOf[MongoSyncResult])
  private val operationMap = new mutable.HashMap[String, MongoSyncOperation]()

  val source: DatabaseProvider = DatabaseProvider(sourceConfig)
  val target: DatabaseProvider = DatabaseProvider(targetConfig)

  object MongoSyncResultDAO extends MongoDAO[MongoSyncResult](source, MongoSyncOperation.SyncLogTableName)

  var terminated = false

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
    terminated = true
  }

}

object MongoSyncer {

  def fromPath(sourceConfigPath: String, targetConfigPath: String): MongoSyncer = {
    val sourceConfig = MongoConfig.fromPath(sourceConfigPath)
    val targetConfig = MongoConfig.fromPath(targetConfigPath)
    MongoSyncer(sourceConfig, targetConfig)
  }
}
