package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.server.LocalServer
import dev.mongocamp.driver.mongodb.sync.SyncStampFixtures._
import dev.mongocamp.driver.mongodb.test.UniversityDatabase
import java.util.concurrent.ConcurrentLinkedQueue
import munit.FunSuite
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Updates.set

// RED tests of Task 11 (11a): needs the seams `stampListener` and `readListener` of MongoSyncOperation, so it does not compile before 11b.
//   private[sync] @volatile var stampListener: Int => Unit   (ids per stamp updateMany)
//   private[sync] @volatile var readListener: String => Unit (left / right before every per-batch find)
// The listeners are members of the operation instance like `batchListener`.
class SyncStampRereadSuite extends FunSuite {

  private lazy val syncer = newSyncer()

  override def beforeAll(): Unit =
    UniversityDatabase.LocalTestServer = LocalServer.fromPath("unit.test.local.mongo.server")

  override def afterAll(): Unit =
    // the server is shut down even if the syncer fails to start, otherwise the port stays bound for the next suite
    try {
      reset(syncer, IdCollection, CustomCollection)
      syncer.terminate()
    }
    finally UniversityDatabase.LocalTestServer.shutdown()

  private class Recorded(operation: MongoSyncOperation) {
    val stamps = new ConcurrentLinkedQueue[Int]()
    val reads  = new ConcurrentLinkedQueue[String]()
    operation.stampListener = ids => stamps.add(ids)
    operation.readListener = side => reads.add(side)
    def run(): List[MongoSyncResult] = operation.excecute(syncer.source, syncer.target)
    def leftReads: Int               = toList(reads).count(_ == "left")
    def rightReads: Int              = toList(reads).count(_ == "right")
  }

  private def id(direction: SyncDirection.SyncDirection, batchSize: Int = 2) = MongoSyncOperation(IdCollection, direction, batchSize = batchSize)

  private def custom(direction: SyncDirection.SyncDirection, batchSize: Int = 2) =
    MongoSyncOperation(CustomCollection, direction, idColumnName = "customId", batchSize = batchSize)

  test("a successful sync with 3 batches stamps nothing per batch and still stamps every document on both sides") {
    reset(syncer, IdCollection)
    try {
      insert(syncer.source, IdCollection, numbered(1, 5))
      val recorded = new Recorded(id(SyncDirection.SourceToTarget))
      val result   = recorded.run().head
      assert(result.acknowledged)
      assertEquals(result.synced, 5)
      assertEquals(toList(recorded.stamps), Nil)
      assertEquals(stampedCount(syncer.source, IdCollection), 5L)
      assertEquals(stampedCount(syncer.target, IdCollection), 5L)
    }
    finally reset(syncer, IdCollection)
  }

  test("a failure in batch 2 stamps the ids of batch 1 on both sides and rethrows into a failed result") {
    reset(syncer, CustomCollection)
    try {
      val missingId = Document("_id" -> new ObjectId(), "value" -> BsonString("no id column"))
      insert(syncer.source, CustomCollection, Seq(customDoc("c1", "v"), customDoc("c2", "v"), missingId, customDoc("c3", "v"), customDoc("c4", "v")))
      val recorded = new Recorded(custom(SyncDirection.SourceToTarget))
      val result   = recorded.run().head
      assert(!result.acknowledged)
      assert(result.exception.exists(_.getMessage.contains("customId")))
      assertEquals(toList(recorded.stamps), List(2, 2), "one stamp per side with the 2 ids of batch 1")
      assertEquals(stampedCustomIds(syncer.source, CustomCollection), Set("c1", "c2"))
      assertEquals(stampedCustomIds(syncer.target, CustomCollection), Set("c1", "c2"))
      assertEquals(customPairs(syncer.target, CustomCollection), List(("c1", "v"), ("c2", "v")))
    }
    finally reset(syncer, CustomCollection)
  }

  test("SourceToTarget with _id never reads the left side per batch and writes the diffed documents") {
    reset(syncer, IdCollection)
    try {
      val docs = numbered(1, 5)
      insert(syncer.source, IdCollection, docs)
      val recorded = new Recorded(id(SyncDirection.SourceToTarget))
      assert(recorded.run().head.acknowledged)
      assertEquals(recorded.leftReads, 0)
      assertEquals(recorded.rightReads, 0)
      assertEquals(numberedDocs(syncer.target, IdCollection), docs)
    }
    finally reset(syncer, IdCollection)
  }

  test("TargetToSource with _id never reads the left side per batch and writes the diffed documents") {
    reset(syncer, IdCollection)
    try {
      val docs = numbered(1, 5)
      insert(syncer.target, IdCollection, docs)
      val recorded = new Recorded(id(SyncDirection.TargetToSource))
      assert(recorded.run().head.acknowledged)
      assertEquals(recorded.leftReads, 0)
      assertEquals(recorded.rightReads, 0)
      assertEquals(numberedDocs(syncer.source, IdCollection), docs)
    }
    finally reset(syncer, IdCollection)
  }

  test("TwoWay with _id and no conflict skips the left read in pass 1 and keeps it in pass 2") {
    reset(syncer, IdCollection)
    try {
      val onlySource = numbered(1, 3, "source")
      val onlyTarget = numbered(4, 6, "target")
      insert(syncer.source, IdCollection, onlySource)
      insert(syncer.target, IdCollection, onlyTarget)
      val recorded = new Recorded(id(SyncDirection.TwoWay))
      assert(recorded.run().forall(_.acknowledged))
      assertEquals(toList(recorded.reads), List("left", "left"), "pass 1: 2 batches without conflict id and no read, pass 2: 2 batches with read")
      assertEquals(numberedDocs(syncer.source, IdCollection), onlySource ++ onlyTarget)
      assertEquals(numberedDocs(syncer.target, IdCollection), onlySource ++ onlyTarget)
    }
    finally reset(syncer, IdCollection)
  }

  // guard against the naive skip: pass 2 has to see what pass 1 wrote, otherwise the target version overwrites the source and the sides stay different
  test("TwoWay with a conflicting document ends equal on both sides, pass 1 reads the conflict id and pass 2 reads the left side") {
    reset(syncer, IdCollection)
    try {
      val sharedId = new ObjectId()
      insert(syncer.source, IdCollection, Seq(Document("_id" -> sharedId, "n" -> 1, "tag" -> "source")))
      insert(syncer.target, IdCollection, Seq(Document("_id" -> sharedId, "n" -> 1, "tag" -> "target")))
      val recorded = new Recorded(id(SyncDirection.TwoWay))
      assert(recorded.run().forall(_.acknowledged))
      assertEquals(recorded.leftReads, 2, "pass 1 reads the conflict id, pass 2 reads the left side")
      val sourceDocs = numberedDocs(syncer.source, IdCollection)
      val targetDocs = numberedDocs(syncer.target, IdCollection)
      assertEquals(sourceDocs, targetDocs)
      assertEquals(sourceDocs.head("tag").asString().getValue, "source")
    }
    finally reset(syncer, IdCollection)
  }

  test("a custom idColumnName keeps the left and right read of every batch in all directions") {
    SyncDirection.values.toList.filter(_ != SyncDirection.TwoWay).foreach {
      direction =>
        reset(syncer, CustomCollection)
        try {
          val db = if (direction == SyncDirection.SourceToTarget) syncer.source else syncer.target
          insert(db, CustomCollection, Seq(customDoc("a", "1"), customDoc("b", "2"), customDoc("c", "3")))
          val recorded = new Recorded(custom(direction))
          assert(recorded.run().head.acknowledged)
          assertEquals(recorded.leftReads, 2, s"$direction left reads")
          assertEquals(recorded.rightReads, 2, s"$direction right reads")
        }
        finally reset(syncer, CustomCollection)
    }
    reset(syncer, CustomCollection)
    try {
      insert(syncer.source, CustomCollection, Seq(customDoc("s1", "1"), customDoc("s2", "2"), customDoc("s3", "3")))
      insert(syncer.target, CustomCollection, Seq(customDoc("t1", "4"), customDoc("t2", "5"), customDoc("t3", "6")))
      val recorded = new Recorded(custom(SyncDirection.TwoWay))
      assert(recorded.run().forall(_.acknowledged))
      assertEquals(recorded.leftReads, 4, "TwoWay left reads (2 batches per pass)")
      assertEquals(recorded.rightReads, 4, "TwoWay right reads (2 batches per pass)")
    }
    finally reset(syncer, CustomCollection)
  }

  // a conflict is read again in pass 1: a change of the left side after the load must survive on both sides (3.3.7 behaviour)
  test("TwoWay with _id keeps a change made to a conflicting source document after the load on both sides") {
    reset(syncer, IdCollection)
    try {
      val sharedId = new ObjectId()
      insert(syncer.source, IdCollection, Seq(Document("_id" -> sharedId, "n" -> 1, "tag" -> "source")))
      insert(syncer.target, IdCollection, Seq(Document("_id" -> sharedId, "n" -> 1, "tag" -> "target")))
      val operation = id(SyncDirection.TwoWay, batchSize = 10)
      var changed   = false
      operation.batchListener = _ => {
        if (!changed) {
          changed = true
          syncer.source.collection(IdCollection).updateOne(equal("n", 1), set("tag", "changed")).result()
        }
      }
      assert(operation.excecute(syncer.source, syncer.target).forall(_.acknowledged))
      val sourceDocs = numberedDocs(syncer.source, IdCollection)
      assertEquals(sourceDocs, numberedDocs(syncer.target, IdCollection))
      assertEquals(sourceDocs.head("tag").asString().getValue, "changed")
    }
    finally reset(syncer, IdCollection)
  }

  // window of TwoWay pass 1: a document that is only in the source is written as loaded, a later delete is not seen
  test("TwoWay with _id writes a source-only document that was deleted after the load, counts it and the next run copies it back") {
    reset(syncer, IdCollection)
    try {
      val docs = numbered(1, 3)
      insert(syncer.source, IdCollection, docs)
      val operation = id(SyncDirection.TwoWay, batchSize = 10)
      var deleted   = false
      operation.batchListener = _ => {
        if (!deleted) {
          deleted = true
          syncer.source.collection(IdCollection).deleteOne(equal("n", 2)).result()
        }
      }
      val first = operation.excecute(syncer.source, syncer.target)
      assert(first.forall(_.acknowledged))
      assertEquals(first.head.synced, 3)
      assertEquals(numberedDocs(syncer.target, IdCollection), docs)
      assertEquals(numberedDocs(syncer.source, IdCollection), docs.filterNot(_("n").asInt32().getValue == 2))
      val second = id(SyncDirection.TwoWay, batchSize = 10).excecute(syncer.source, syncer.target)
      assert(second.forall(_.acknowledged))
      assertEquals(second.map(_.synced), List(0, 1), "pass 2 copies the document back to the source")
      assertEquals(numberedDocs(syncer.source, IdCollection), docs)
      assertEquals(numberedDocs(syncer.target, IdCollection), docs)
    }
    finally reset(syncer, IdCollection)
  }

  // the conflict ids are compared by value like MongoDB does: Int32 1 on the source and Int64 1 on the target are the same document
  test("TwoWay with _id reads a conflict again in pass 1 although the ids differ in the BSON number type") {
    reset(syncer, IdCollection)
    try {
      syncer.source.collection(IdCollection).insertOne(Document("_id" -> BsonInt32(1), "a" -> 1)).result()
      syncer.target.collection(IdCollection).insertOne(Document("_id" -> BsonInt64(1L), "a" -> 2)).result()
      val operation = id(SyncDirection.TwoWay, batchSize = 10)
      val recorded  = new Recorded(operation)
      var calls     = 0
      var pass1     = -1
      operation.batchListener = _ => {
        calls += 1
        if (calls == 1) syncer.source.collection(IdCollection).updateOne(equal("a", 1), set("a", 3)).result()
        else if (calls == 2) pass1 = recorded.leftReads
      }
      val results = recorded.run()
      assertEquals(pass1, 1, "the left side is read again in pass 1 (before pass 2 starts)")
      // the server treats NumberInt(1) and NumberLong(1) as the same _id, so replacing one by the other is allowed
      assert(results.forall(_.acknowledged))
      assertEquals(syncer.source.dao(IdCollection).find().resultList().map(_("a").asInt32().getValue), Seq(3))
      assertEquals(syncer.target.dao(IdCollection).find().resultList().map(_("a").asInt32().getValue), Seq(3))
    }
    finally reset(syncer, IdCollection)
  }

  test("TwoWay with _id in one batch writes a source-only document as loaded and reads the conflicts again, a conflict deleted after the load is not written") {
    reset(syncer, IdCollection)
    try {
      val onlySource = numbered(1, 1, "source")
      val id2        = new ObjectId()
      val id3        = new ObjectId()
      insert(
        syncer.source,
        IdCollection,
        onlySource ++ Seq(Document("_id" -> id2, "n" -> 2, "tag" -> "source"), Document("_id" -> id3, "n" -> 3, "tag" -> "source"))
      )
      insert(syncer.target, IdCollection, Seq(Document("_id" -> id2, "n" -> 2, "tag" -> "target"), Document("_id" -> id3, "n" -> 3, "tag" -> "target")))
      val operation = id(SyncDirection.TwoWay, batchSize = 10)
      val recorded  = new Recorded(operation)
      var calls     = 0
      var pass1     = -1
      operation.batchListener = _ => {
        calls += 1
        if (calls == 1) syncer.source.collection(IdCollection).deleteOne(equal("n", 2)).result()
        else if (calls == 2) pass1 = recorded.leftReads
      }
      val results = recorded.run()
      assert(results.forall(_.acknowledged))
      assertEquals(results.head.synced, 2, "the source-only document and the remaining conflict")
      assertEquals(pass1, 1, "exactly one left read in pass 1")
      // pass 2 brings the target version of the deleted document back to the source (3.3.7 behaviour)
      val sourceDocs = numberedDocs(syncer.source, IdCollection)
      assertEquals(sourceDocs, numberedDocs(syncer.target, IdCollection))
      assertEquals(sourceDocs.map(_("tag").asString().getValue), Seq("source", "target", "source"))
    }
    finally reset(syncer, IdCollection)
  }

  test("a failure in batch 3 stamps the completed ids of batches 1 and 2 in chunks of batchSize on both sides") {
    reset(syncer, CustomCollection)
    try {
      val missingId = Document("_id" -> new ObjectId(), "value" -> BsonString("no id column"))
      insert(
        syncer.source,
        CustomCollection,
        Seq(customDoc("c1", "v"), customDoc("c2", "v"), customDoc("c3", "v"), customDoc("c4", "v"), missingId, customDoc("c5", "v"))
      )
      val recorded = new Recorded(custom(SyncDirection.SourceToTarget))
      val result   = recorded.run().head
      assert(!result.acknowledged)
      assert(result.exception.exists(_.getMessage.contains("customId")))
      assertEquals(toList(recorded.stamps), List(2, 2, 2, 2), "2 chunks of 2 ids, left then right per chunk")
      assertEquals(stampedCustomIds(syncer.source, CustomCollection), Set("c1", "c2", "c3", "c4"))
      assertEquals(stampedCustomIds(syncer.target, CustomCollection), Set("c1", "c2", "c3", "c4"))
    }
    finally reset(syncer, CustomCollection)
  }

  test("a failing stamp keeps the original exception, adds the stamp failure as suppressed and skips the remaining stamps") {
    reset(syncer, CustomCollection)
    try {
      val missingId = Document("_id" -> new ObjectId(), "value" -> BsonString("no id column"))
      insert(
        syncer.source,
        CustomCollection,
        Seq(customDoc("c1", "v"), customDoc("c2", "v"), customDoc("c3", "v"), customDoc("c4", "v"), missingId, customDoc("c5", "v"))
      )
      val operation = custom(SyncDirection.SourceToTarget)
      val calls     = new java.util.concurrent.atomic.AtomicInteger(0)
      operation.stampListener = _ => {
        calls.incrementAndGet()
        throw new IllegalStateException("stamp failed")
      }
      val result = operation.excecute(syncer.source, syncer.target).head
      assert(!result.acknowledged)
      val exception = result.exception.get
      assert(exception.isInstanceOf[IllegalArgumentException])
      assert(exception.getMessage.contains("customId"))
      assertEquals(exception.getSuppressed.length, 1)
      assertEquals(exception.getSuppressed.head.getMessage, "stamp failed")
      assertEquals(calls.get(), 1, "the remaining chunks are not stamped")
      assertEquals(stampedCount(syncer.source, CustomCollection), 0L)
      assertEquals(stampedCount(syncer.target, CustomCollection), 0L)
    }
    finally reset(syncer, CustomCollection)
  }

  // documents the window of the skipped re-read: the document deleted after the load is written as loaded, the next run converges
  test("a source document deleted after the load is written as loaded and a second run converges") {
    reset(syncer, IdCollection)
    try {
      val docs = numbered(1, 3)
      insert(syncer.source, IdCollection, docs)
      val operation = id(SyncDirection.SourceToTarget, batchSize = 10)
      var deleted   = false
      operation.batchListener = _ => {
        if (!deleted) {
          deleted = true
          syncer.source.collection(IdCollection).deleteOne(equal("n", 2)).result()
        }
      }
      val first = operation.excecute(syncer.source, syncer.target).head
      assert(first.acknowledged)
      assertEquals(first.synced, 3)
      assertEquals(numberedDocs(syncer.target, IdCollection), docs, "the loaded version of the deleted document is written")
      assertEquals(numberedDocs(syncer.source, IdCollection), docs.filterNot(_("n").asInt32().getValue == 2))
      val second = id(SyncDirection.SourceToTarget, batchSize = 10).excecute(syncer.source, syncer.target).head
      assert(second.acknowledged)
      assertEquals(second.synced, 0)
      assertEquals(second.exception, None)
    }
    finally reset(syncer, IdCollection)
  }

  test("only the transferred documents are stamped, a document that was not part of the diff keeps its previous state on both sides") {
    reset(syncer, IdCollection)
    try {
      val same = numbered(1, 1).head
      insert(syncer.source, IdCollection, Seq(same))
      insert(syncer.target, IdCollection, Seq(same))
      insert(syncer.target, IdCollection, Seq(Document("_id" -> new ObjectId(), "n" -> 9, "tag" -> "target-only")))
      insert(syncer.source, IdCollection, numbered(2, 3))
      val result = id(SyncDirection.SourceToTarget).excecute(syncer.source, syncer.target).head
      assert(result.acknowledged)
      assertEquals(result.synced, 2)
      assertEquals(stampedNumbers(syncer.source, IdCollection), Set(2, 3))
      assertEquals(stampedNumbers(syncer.target, IdCollection), Set(2, 3))
    }
    finally reset(syncer, IdCollection)
  }

}
