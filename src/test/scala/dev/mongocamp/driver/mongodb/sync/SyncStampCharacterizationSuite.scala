package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.server.LocalServer
import dev.mongocamp.driver.mongodb.sync.SyncStampFixtures._
import dev.mongocamp.driver.mongodb.test.UniversityDatabase
import munit.FunSuite
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.ReplaceOneModel
import org.mongodb.scala.model.ReplaceOptions
import org.mongodb.scala.model.WriteModel
import scala.util.Try

// Characterization of the 3.3.7 / current sync behaviour (stamps and per-batch re-read). Uses no new seams, so it runs against the old code
// and has to stay GREEN after Task 11.
class SyncStampCharacterizationSuite extends FunSuite {

  private lazy val syncer = newSyncer()

  override def beforeAll(): Unit =
    UniversityDatabase.LocalTestServer = LocalServer.fromPath("unit.test.local.mongo.server")

  override def afterAll(): Unit =
    // the server is shut down even if the syncer fails to start, otherwise the port stays bound for the next suite
    try {
      reset(syncer, IdCollection, CustomCollection, ReferenceName)
      syncer.terminate()
    }
    finally UniversityDatabase.LocalTestServer.shutdown()

  private def run(operation: MongoSyncOperation): List[MongoSyncResult] = operation.excecute(syncer.source, syncer.target)

  test("a multi batch sync stamps every document on both sides and writes the documents as diffed") {
    reset(syncer, IdCollection)
    try {
      val docs = numbered(1, 5)
      insert(syncer.source, IdCollection, docs)
      val result = run(MongoSyncOperation(IdCollection, SyncDirection.SourceToTarget, batchSize = 2)).head
      assert(result.acknowledged)
      assertEquals(result.exception, None)
      assertEquals(result.synced, 5)
      assertEquals(stampedCount(syncer.source, IdCollection), 5L)
      assertEquals(stampedCount(syncer.target, IdCollection), 5L)
      assertEquals(numberedDocs(syncer.target, IdCollection), numberedDocs(syncer.source, IdCollection))
      assertEquals(numberedDocs(syncer.target, IdCollection), docs)
    }
    finally reset(syncer, IdCollection)
  }

  test("TargetToSource writes the diffed documents into the source and stamps both sides") {
    reset(syncer, IdCollection)
    try {
      val docs = numbered(1, 5)
      insert(syncer.target, IdCollection, docs)
      val result = run(MongoSyncOperation(IdCollection, SyncDirection.TargetToSource, batchSize = 2)).head
      assert(result.acknowledged)
      assertEquals(result.synced, 5)
      assertEquals(numberedDocs(syncer.source, IdCollection), docs)
      assertEquals(stampedCount(syncer.source, IdCollection), 5L)
      assertEquals(stampedCount(syncer.target, IdCollection), 5L)
    }
    finally reset(syncer, IdCollection)
  }

  test("TwoWay with batches transfers new documents both ways and stamps everything") {
    reset(syncer, IdCollection)
    try {
      val onlySource = numbered(1, 3, "source")
      val onlyTarget = numbered(4, 6, "target")
      insert(syncer.source, IdCollection, onlySource)
      insert(syncer.target, IdCollection, onlyTarget)
      val results = run(MongoSyncOperation(IdCollection, SyncDirection.TwoWay, batchSize = 2))
      assertEquals(results.size, 2)
      assert(results.forall(_.acknowledged))
      assertEquals(results.map(_.synced), List(3, 3))
      val expected = onlySource ++ onlyTarget
      assertEquals(numberedDocs(syncer.source, IdCollection), expected)
      assertEquals(numberedDocs(syncer.target, IdCollection), expected)
      assertEquals(stampedCount(syncer.source, IdCollection), 6L)
      assertEquals(stampedCount(syncer.target, IdCollection), 6L)
    }
    finally reset(syncer, IdCollection)
  }

  test("TwoWay with a conflicting document ends with the same content on both sides, the source version") {
    reset(syncer, IdCollection)
    try {
      val sharedId = new ObjectId()
      insert(syncer.source, IdCollection, Seq(Document("_id" -> sharedId, "n" -> 1, "tag" -> "source")))
      insert(syncer.target, IdCollection, Seq(Document("_id" -> sharedId, "n" -> 1, "tag" -> "target")))
      val results = run(MongoSyncOperation(IdCollection, SyncDirection.TwoWay, batchSize = 2))
      assert(results.forall(_.acknowledged))
      val sourceDocs = numberedDocs(syncer.source, IdCollection)
      val targetDocs = numberedDocs(syncer.target, IdCollection)
      assertEquals(sourceDocs, targetDocs)
      assertEquals(sourceDocs.size, 1)
      assertEquals(sourceDocs.head("tag").asString().getValue, "source")
    }
    finally reset(syncer, IdCollection)
  }

  test("a failure in batch 2 leaves batch 1 stamped on both sides and batch 2 unstamped") {
    reset(syncer, CustomCollection)
    try {
      val missingId = Document("_id" -> new ObjectId(), "value" -> BsonString("no id column"))
      insert(syncer.source, CustomCollection, Seq(customDoc("c1", "v"), customDoc("c2", "v"), missingId, customDoc("c3", "v"), customDoc("c4", "v")))
      val result = run(MongoSyncOperation(CustomCollection, SyncDirection.SourceToTarget, idColumnName = "customId", batchSize = 2)).head
      assert(!result.acknowledged)
      assert(result.exception.exists(_.getMessage.contains("customId")))
      assertEquals(customPairs(syncer.target, CustomCollection), List(("c1", "v"), ("c2", "v")))
      assertEquals(stampedCustomIds(syncer.source, CustomCollection), Set("c1", "c2"))
      assertEquals(stampedCustomIds(syncer.target, CustomCollection), Set("c1", "c2"))
    }
    finally reset(syncer, CustomCollection)
  }

  test("a custom idColumnName transfers documents in every direction with batches") {
    reset(syncer, CustomCollection)
    try {
      insert(syncer.source, CustomCollection, Seq(customDoc("s1", "a"), customDoc("s2", "b"), customDoc("s3", "c")))
      insert(syncer.target, CustomCollection, Seq(customDoc("t1", "d"), customDoc("t2", "e"), customDoc("t3", "f")))
      assert(run(MongoSyncOperation(CustomCollection, SyncDirection.SourceToTarget, idColumnName = "customId", batchSize = 2)).head.acknowledged)
      assertEquals(customPairs(syncer.target, CustomCollection).map(_._1), List("s1", "s2", "s3", "t1", "t2", "t3"))
      assertEquals(customPairs(syncer.source, CustomCollection).map(_._1), List("s1", "s2", "s3"))
      assert(run(MongoSyncOperation(CustomCollection, SyncDirection.TargetToSource, idColumnName = "customId", batchSize = 2)).head.acknowledged)
      assertEquals(customPairs(syncer.source, CustomCollection), customPairs(syncer.target, CustomCollection))
      reset(syncer, CustomCollection)
      insert(syncer.source, CustomCollection, Seq(customDoc("s1", "a"), customDoc("s2", "b"), customDoc("s3", "c")))
      insert(syncer.target, CustomCollection, Seq(customDoc("t1", "d"), customDoc("t2", "e"), customDoc("t3", "f")))
      val results = run(MongoSyncOperation(CustomCollection, SyncDirection.TwoWay, idColumnName = "customId", batchSize = 2))
      assert(results.forall(_.acknowledged))
      assertEquals(customPairs(syncer.source, CustomCollection).map(_._1), List("s1", "s2", "s3", "t1", "t2", "t3"))
      assertEquals(customPairs(syncer.source, CustomCollection), customPairs(syncer.target, CustomCollection))
    }
    finally reset(syncer, CustomCollection)
  }

  // the reference replays the same ordered upserts the sync issues for one batch (documents in natural order, one ReplaceOne per document)
  test("duplicates of a custom id column give the same result as the ordered upserts of one batch") {
    reset(syncer, CustomCollection, ReferenceName)
    try {
      val docs = Seq(customDoc("d1", "first"), customDoc("d1", "second"), customDoc("d2", "other"))
      insert(syncer.source, CustomCollection, docs)
      val requests: List[WriteModel[Document]] = syncer.source
        .dao(CustomCollection)
        .find()
        .resultList()
        .map(
          doc => ReplaceOneModel(equal("customId", doc("customId")), doc, ReplaceOptions().upsert(true)): WriteModel[Document]
        )
        .toList
      val reference = Try(syncer.target.dao(ReferenceName).bulkWrite(requests).result())
      val result    = run(MongoSyncOperation(CustomCollection, SyncDirection.SourceToTarget, idColumnName = "customId", batchSize = 10)).head
      assertEquals(result.exception.isEmpty, reference.isSuccess)
      assertEquals(customPairs(syncer.target, CustomCollection), customPairs(syncer.target, ReferenceName))
    }
    finally reset(syncer, CustomCollection, ReferenceName)
  }
}
