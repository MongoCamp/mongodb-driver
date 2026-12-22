package dev.mongocamp.driver.mongodb.sync

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.ConfigHelper
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.sync.SyncDirection.SyncDirection
import java.util.Date
import org.mongodb.scala.bson.BsonValue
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
  * Documents are compared by full content (loaded completely into memory on both sides, so this is meant for small to medium collections). Every document that
  * is new or differs is written with one `bulkWrite` per batch as `ReplaceOne` with upsert, so a changed document overwrites its counterpart in the other
  * database. Deletions are never transferred.
  *
  * With [[SyncDirection.TwoWay]] each direction is copied separately: the last writer per direction wins and there is no conflict resolution. If a document was
  * changed on both sides, the sync does not decide which version is correct.
  *
  * Documents to transfer are processed in batches of `batchSize` (default `dev.mongocamp.mongodb.sync.batchSize`, 1000): each batch is written with one
  * `bulkWrite`; whether a batch is read again with `$in` is described below. This avoids oversized filters, but the diff still loads both collections
  * completely into memory. `batchSize` must be greater than 0, otherwise the constructor throws an `IllegalArgumentException`.
  *
  * After a successful run the transferred documents (and only those) are stamped on both sides, with one `updateMany` per side and batch of ids. With `_id` as
  * id column `SourceToTarget` and `TargetToSource` write the documents as loaded, and the first `TwoWay` pass writes documents that exist only on the left side
  * as loaded and reads again (one `$in` per batch) every document that exists on both sides with different content. Custom id columns and the second `TwoWay`
  * pass read every batch again. With the One-Way directions and for documents that are new in the first `TwoWay` pass, a change on the left side after the load
  * is transferred by the next run; a document that was deleted there after the load (a document that exists only on the left side) is written anyway and
  * counted in `synced` (deletions are never transferred, so it stays on the other side, and `TwoWay` brings it back in the next run).
  *
  * If a batch fails, the batches before it stay written and, best effort, their ids are stamped with the sync date in `_lastSync`/`_lastUpdate` on both sides
  * (if a stamp call fails, the remaining ones are skipped and the stamp failure is added as suppressed exception); the returned `MongoSyncResult` holds the
  * exception and is not acknowledged. Because documents are written with upsert, a rerun only transfers the remaining documents and is safe.
  *
  * All waits use the configured `dev.mongocamp.mongodb.sync.maxWait` (seconds).
  */
// the deprecated syncStrategy parameter (and the members the compiler generates for it) stays for source compatibility until removal
@annotation.nowarn("cat=deprecation&msg=[sS]yncStrategy")
case class MongoSyncOperation(
  collectionName: String,
  syncDirection: SyncDirection = SyncDirection.SourceToTarget,
  @deprecated("only SyncAll exists; parameter has no effect", "4.0.0")
  syncStrategy: SyncStrategy.SyncStrategy = SyncStrategy.SyncAll,
  idColumnName: String = DatabaseProvider.ObjectIdKey,
  batchSize: Int = MongoSyncOperation.BatchSize
) extends LazyLogging
    with Filter {

  require(batchSize > 0, s"batchSize must be greater than 0 but was $batchSize")

  // test hook of this instance: called with the number of ids of every batch before its `$in` query is issued
  @volatile private[sync] var batchListener: Int => Unit = _ => ()

  // test hook of this instance: called with the number of ids of every stamp `updateMany` of the failure path
  @volatile private[sync] var stampListener: Int => Unit = _ => ()

  // test hook of this instance: called with "left" or "right" before every per-batch `find`
  @volatile private[sync] var readListener: String => Unit = _ => ()

  private[sync] def maxWaitDuration: Duration = Duration(MongoSyncOperation.MaxWait, SECONDS)

  // MongoDB matches numbers by value across Int32, Int64, Double and Decimal128, so ids are compared the same way
  private[sync] def idKey(value: BsonValue): Any =
    if (value.isNumber) {
      // NaN and Infinity have no BigDecimal, they are compared as they are; a Decimal128 negative zero equals zero in MongoDB (a Double -0.0 is already converted to 0)
      scala.util.Try(value.asNumber().decimal128Value().bigDecimalValue()).toOption match {
        case Some(decimal) => if (decimal.stripTrailingZeros().scale() <= 0) BigInt(decimal.toBigInteger) else decimal.stripTrailingZeros()
        case None          =>
          val d = value.asNumber().doubleValue()
          // Double and Decimal128 NaN / Infinity are equal in MongoDB, so they get one key (as text, a boxed NaN is not equal to itself)
          if (d == 0.0) BigInt(0) else if (d.isNaN || d.isInfinite) d.toString else value
      }
    }
    else value

  // with a custom id column the documents are matched by that column, so the counterpart's own _id must not make equal documents differ
  private def comparable(documents: Seq[Document]): Seq[Document] =
    if (DatabaseProvider.ObjectIdKey == idColumnName) documents else documents.map(_ - DatabaseProvider.ObjectIdKey)

  // which ids of a batch are read again from the left side: a custom id column and pass 2 of TwoWay (its diff predates what pass 1 wrote) read all,
  // with _id the one-way syncs read none and pass 1 of TwoWay only the documents that exist on both sides with different content
  private def rereadNone: BsonValue => Boolean                                       = _ => false
  private def rereadAll: BsonValue => Boolean                                        = _ => true
  private def rereadAllUnless(skippable: BsonValue => Boolean): BsonValue => Boolean =
    if (DatabaseProvider.ObjectIdKey == idColumnName) skippable else rereadAll

  def excecute(source: DatabaseProvider, target: DatabaseProvider): List[MongoSyncResult] =
    try {
      val sourceInfos: Seq[Document] = comparable(source.dao(collectionName).find().results(MongoSyncOperation.MaxWait))
      val targetInfos: Seq[Document] = comparable(target.dao(collectionName).find().results(MongoSyncOperation.MaxWait))

      if (SyncDirection.SourceToTarget == syncDirection) {
        val diff = sourceInfos.diff(targetInfos)
        List(syncInternal(source, target, targetInfos.size, diff, maxWaitDuration, rereadLeft = rereadAllUnless(rereadNone)))
      }
      else if (SyncDirection.TargetToSource == syncDirection) {
        val diff = targetInfos.diff(sourceInfos)
        List(syncInternal(target, source, sourceInfos.size, diff, maxWaitDuration, rereadLeft = rereadAllUnless(rereadNone)))
      }
      else if (SyncDirection.TwoWay == syncDirection) {
        val sourceDiff = sourceInfos.diff(targetInfos)
        val targetDiff = targetInfos.diff(sourceInfos)
        // documents that exist on both sides with different content (ids compared by value): only these can lose a concurrent change when pass 1 writes the loaded version
        val conflictKeys: Set[Any] =
          sourceDiff
            .flatMap(_.get(DatabaseProvider.ObjectIdKey))
            .map(idKey)
            .toSet
            .intersect(targetDiff.flatMap(_.get(DatabaseProvider.ObjectIdKey)).map(idKey).toSet)
        List(
          syncInternal(
            source,
            target,
            targetInfos.size,
            sourceDiff,
            maxWaitDuration,
            rereadLeft = rereadAllUnless(
              value => conflictKeys.contains(idKey(value))
            )
          ),
          syncInternal(target, source, sourceInfos.size, targetDiff, maxWaitDuration, rereadLeft = rereadAll)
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
    maxWait: Duration,
    rereadLeft: BsonValue => Boolean
  ): MongoSyncResult = {
    val start       = System.currentTimeMillis()
    val syncDate    = new Date()
    var syncedCount = 0
    val update      = combine(set(MongoSyncOperation.SyncColumnLastSync, syncDate), set(MongoSyncOperation.SyncColumnLastUpdate, syncDate))
    if (documentsToSync.nonEmpty) {
      val completedIds = scala.collection.mutable.ArrayBuffer.empty[BsonValue]
      try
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
            val rereadIds               = idSet.filter(rereadLeft)
            val filtered: Seq[Document] =
              if (rereadIds.isEmpty) batch
              else {
                readListener("left")
                // documents that are not read again are written as loaded, a re-read document that is gone from the left side is not written
                batch.filterNot(
                  doc => rereadIds.contains(doc(idColumnName))
                ) ++
                  left.dao(collectionName).find(valueFilter(idColumnName, rereadIds)).results(maxWait)
              }
            // the _id of an existing counterpart is immutable: with a custom id column it is dropped when replacing, new documents keep theirs
            val existingIds: Set[Any] =
              if (DatabaseProvider.ObjectIdKey == idColumnName) Set.empty
              else {
                readListener("right")
                right.dao(collectionName).find(valueFilter(idColumnName, idSet)).results(maxWait).flatMap(_.get(idColumnName)).map(idKey).toSet
              }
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
            completedIds ++= idSet
        }
      catch {
        case e: Exception =>
          // a failure in a batch leaves the finished batches consistent: stamp their ids on both sides, then rethrow the original failure
          try
            completedIds.grouped(batchSize).foreach {
              chunk =>
                val chunkIds = chunk.toSet
                stampListener(chunkIds.size)
                left.dao(collectionName).updateMany(valueFilter(idColumnName, chunkIds), update).result(maxWait)
                stampListener(chunkIds.size)
                right.dao(collectionName).updateMany(valueFilter(idColumnName, chunkIds), update).result(maxWait)
            }
          catch { case stampError: Exception => e.addSuppressed(stampError) }
          throw e
      }
      // only the transferred documents are stamped, a document that was not part of the diff (or was inserted meanwhile) keeps its state
      completedIds.grouped(batchSize).foreach {
        chunk =>
          val chunkIds = chunk.toSet
          left.dao(collectionName).updateMany(valueFilter(idColumnName, chunkIds), update).result(maxWait)
          right.dao(collectionName).updateMany(valueFilter(idColumnName, chunkIds), update).result(maxWait)
      }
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
