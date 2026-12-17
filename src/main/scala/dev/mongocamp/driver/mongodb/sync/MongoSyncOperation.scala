package dev.mongocamp.driver.mongodb.sync

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.ConfigHelper
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.sync.SyncDirection.SyncDirection
import dev.mongocamp.driver.mongodb.sync.SyncStrategy.SyncStrategy
import java.util.Date
import org.mongodb.scala.bson.BsonValue
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.ReplaceOneModel
import org.mongodb.scala.model.ReplaceOptions
import org.mongodb.scala.model.Updates._
import org.mongodb.scala.model.WriteModel
import org.mongodb.scala.Document
import scala.concurrent.duration.Duration
import scala.concurrent.duration.SECONDS

/** Synchronizes one collection between a source and a target database.
  *
  * Documents are compared by full content (loaded completely into memory on both sides, so this is meant for small to medium collections). Every
  * document that is new or differs is written with one `bulkWrite` per sync run as `ReplaceOne` with upsert, so a changed document overwrites its
  * counterpart in the other database. Deletions are never transferred.
  *
  * With [[SyncDirection.TwoWay]] each direction is copied separately: the last writer per direction wins and there is no conflict resolution. If a
  * document was changed on both sides, the sync does not decide which version is correct.
  *
  * Documents to transfer are processed in batches of `batchSize` (default `dev.mongocamp.mongodb.sync.batchSize`, 1000): each batch loads its
  * documents with one `$in` filter on at most `batchSize` ids and writes them with one `bulkWrite`. This avoids oversized filters, but the diff
  * still loads both collections completely into memory. `batchSize` must be greater than 0, otherwise the constructor throws an
  * `IllegalArgumentException`.
  *
  * Each completed batch is stamped on both sides with one extra `updateMany` per side.
  *
  * If a batch fails, the batches before it stay written and carry the sync date in `_lastSync`/`_lastUpdate` on both sides; the returned
  * `MongoSyncResult` holds the exception and is not acknowledged. Because documents are written with upsert, a rerun only transfers the
  * remaining documents and is safe.
  *
  * All waits use the configured `dev.mongocamp.mongodb.sync.maxWait` (seconds).
  */
case class MongoSyncOperation(
  collectionName: String,
  syncDirection: SyncDirection = SyncDirection.SourceToTarget,
  @deprecated("only SyncAll exists; parameter has no effect", "4.0.0")
  syncStrategy: SyncStrategy = SyncStrategy.SyncAll,
  idColumnName: String = DatabaseProvider.ObjectIdKey,
  batchSize: Int = MongoSyncOperation.BatchSize
) extends LazyLogging
    with Filter {

  require(batchSize > 0, s"batchSize must be greater than 0 but was $batchSize")

  // test hook of this instance: called with the number of ids of every batch before its `$in` query is issued
  @volatile private[sync] var batchListener: Int => Unit = _ => ()

  private[sync] def maxWaitDuration: Duration = Duration(MongoSyncOperation.MaxWait, SECONDS)

  // MongoDB matches numbers by value across Int32, Int64, Double and Decimal128, so ids are compared the same way
  private[sync] def idKey(value: BsonValue): Any =
    if (value.isNumber) {
      // NaN and Infinity have no BigDecimal, they are compared as they are; a Decimal128 negative zero equals zero in MongoDB (a Double -0.0 is already converted to 0)
      scala.util.Try(value.asNumber().decimal128Value().bigDecimalValue()).toOption match {
        case Some(decimal) => if (decimal.stripTrailingZeros().scale() <= 0) BigInt(decimal.toBigInteger) else decimal.stripTrailingZeros()
        case None =>
          val d = value.asNumber().doubleValue()
          // Double and Decimal128 NaN / Infinity are equal in MongoDB, so they get one key (as text, a boxed NaN is not equal to itself)
          if (d == 0.0) BigInt(0) else if (d.isNaN || d.isInfinite) d.toString else value
      }
    }
    else value

  // with a custom id column the documents are matched by that column, so the counterpart's own _id must not make equal documents differ
  private def comparable(documents: Seq[Document]): Seq[Document] =
    if (DatabaseProvider.ObjectIdKey == idColumnName) documents else documents.map(_ - DatabaseProvider.ObjectIdKey)

  def excecute(source: DatabaseProvider, target: DatabaseProvider): List[MongoSyncResult] =
    try {
      val sourceInfos: Seq[Document] = comparable(source.dao(collectionName).find().results(MongoSyncOperation.MaxWait))
      val targetInfos: Seq[Document] = comparable(target.dao(collectionName).find().results(MongoSyncOperation.MaxWait))

      if (SyncDirection.SourceToTarget == syncDirection) {
        val diff = sourceInfos.diff(targetInfos)
        List(syncInternal(source, target, targetInfos.size, diff, maxWaitDuration))
      }
      else if (SyncDirection.TargetToSource == syncDirection) {
        val diff = targetInfos.diff(sourceInfos)
        List(syncInternal(target, source, sourceInfos.size, diff, maxWaitDuration))
      }
      else if (SyncDirection.TwoWay == syncDirection) {
        List(
          syncInternal(source, target, targetInfos.size, sourceInfos.diff(targetInfos), maxWaitDuration),
          syncInternal(target, source, sourceInfos.size, targetInfos.diff(sourceInfos), maxWaitDuration)
        )
      }
      else {
        List(MongoSyncResult(collectionName))
      }
    }
    catch {
      case e: Exception =>
        logger.error(e.getMessage, e)
        List(MongoSyncResult(collectionName, exception = Some(e)))
    }

  private def syncInternal(
    left: DatabaseProvider,
    right: DatabaseProvider,
    countBefore: Int,
    documentsToSync: Seq[Document],
    maxWait: Duration
  ): MongoSyncResult = {
    val start                   = System.currentTimeMillis()
    val syncDate                = new Date()
    var syncedCount = 0
    val update = combine(set(MongoSyncOperation.SyncColumnLastSync, syncDate), set(MongoSyncOperation.SyncColumnLastUpdate, syncDate))
    if (documentsToSync.nonEmpty) {
      documentsToSync.grouped(batchSize).foreach {
        batch =>
          val idSet: Set[BsonValue] = batch
            .map(
              doc =>
                doc.get(idColumnName) match {
                  case Some(value) if !value.isNull => value
                  case _                            => throw new IllegalArgumentException(s"document has no value in id column '$idColumnName'")
                }
            )
            .toSet
          batchListener(idSet.size)
          val filtered: Seq[Document] = left.dao(collectionName).find(valueFilter(idColumnName, idSet)).results(maxWait)
          // the _id of an existing counterpart is immutable: with a custom id column it is dropped when replacing, new documents keep theirs
          val existingIds: Set[Any] =
            if (DatabaseProvider.ObjectIdKey == idColumnName) Set.empty
            else right.dao(collectionName).find(valueFilter(idColumnName, idSet)).results(maxWait).flatMap(_.get(idColumnName)).map(idKey).toSet
          val requests: List[WriteModel[Document]] = filtered
            .map(
              doc => {
                val replacement = if (existingIds.contains(idKey(doc(idColumnName)))) doc - DatabaseProvider.ObjectIdKey else doc
                ReplaceOneModel(equal(idColumnName, doc(idColumnName)), replacement, ReplaceOptions().upsert(true)): WriteModel[Document]
              }
            )
            .toList
          if (requests.nonEmpty) {
            right.dao(collectionName).bulkWrite(requests).result(maxWait)
          }
          syncedCount += filtered.size
          // stamp the completed batch on both sides right away, so a failure in a later batch leaves the finished batches consistent
          left.dao(collectionName).updateMany(valueFilter(idColumnName, idSet), update).result(maxWait)
          right.dao(collectionName).updateMany(valueFilter(idColumnName, idSet), update).result(maxWait)
      }
      left.dao(collectionName).updateMany(Map(), update).result(maxWait)
      right.dao(collectionName).updateMany(Map(), update).result(maxWait)
    }
    val countAfter: Int = right.dao(collectionName).count().result(maxWait).toInt
    MongoSyncResult(collectionName, syncDate, acknowleged = true, syncedCount, countBefore, countAfter, (System.currentTimeMillis() - start))
  }
}

object MongoSyncOperation extends ConfigHelper {
  val MaxWaitDefault = 600
  val MaxWait: Int   = intConfig(configPath = "dev.mongocamp.mongodb.sync", key = "maxWait", default = MaxWaitDefault)

  val BatchSizeDefault = 1000
  val BatchSize: Int   = intConfig(configPath = "dev.mongocamp.mongodb.sync", key = "batchSize", default = BatchSizeDefault)

  val SyncColumnLastSync: String   = stringConfig(configPath = "dev.mongocamp.mongodb.sync", key = "syncColumnLastSync", default = "_lastSync").get
  val SyncColumnLastUpdate: String = stringConfig(configPath = "dev.mongocamp.mongodb.sync", key = "syncColumnLastUpdate", default = "_lastUpdate").get

  val WriteSyncLogOnMaster: Boolean = booleanConfig(configPath = "dev.mongocamp.mongodb.sync", key = "writeSyncLogOnMaster")
  val SyncLogTableNameDefault       = "mongo-sync-log"
  val SyncLogTableName: String      = stringConfig(configPath = "dev.mongocamp.mongodb.sync", key = "syncLogTableName", default = SyncLogTableNameDefault).get
}
