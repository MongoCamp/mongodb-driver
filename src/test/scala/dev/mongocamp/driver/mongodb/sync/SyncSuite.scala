package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.server.LocalServer
import dev.mongocamp.driver.mongodb.sync.TestSync._
import dev.mongocamp.driver.mongodb.test.UniversityDatabase
import munit.FunSuite
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Updates.set
import scala.jdk.CollectionConverters._

class SyncSuite extends FunSuite {

  val CountSmall  = 5
  val CountMedium = 500

  override def beforeAll(): Unit =
    UniversityDatabase.LocalTestServer = LocalServer.fromPath("unit.test.local.mongo.server")

  override def afterAll(): Unit =
    // the server is shut down even if the syncer fails to start, otherwise the port stays bound for the next suite
    try {
      // #region sync-terminate
      TestSync.mongoSyncer.terminate()
      // #endregion sync-terminate
    }
    finally UniversityDatabase.LocalTestServer.shutdown()

  test("Collection should be synced from source to target") {
    var result: MongoSyncResult = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowledged)
    TestSync.insertIntoSource(CountMedium, TestCollectionSourceTargetName)
    // #region sync-run
    result = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowledged)
    assertEquals(result.synced, 500)
    assertEquals(result.countBefore, 0)
    assertEquals(result.countAfter, 500)
    // #endregion sync-run
    assertEquals(TestSync.targetCount(TestCollectionSourceTargetName), 500L)
    result = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowledged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.synced, 0)

    TestSync.insertIntoSource(CountSmall, TestCollectionSourceTargetName)
    result = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowledged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.countAfter, 505)
    assertEquals(result.synced, 5)
    assertEquals(TestSync.targetCount(TestCollectionSourceTargetName), 505L)

    TestSync.insertIntoTarget(CountSmall, TestCollectionSourceTargetName)
    assertEquals(TestSync.targetCount(TestCollectionSourceTargetName), 510L)
    val resultList = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName)
    result = resultList.head
    assert(result.acknowledged)
    assertEquals(result.countBefore, 510)
    assertEquals(result.synced, 0)
    assertEquals(TestSync.sourceCount(TestCollectionSourceTargetName), 505L)
  }

  test("changed documents are replaced in target instead of failing with duplicate key") {
    val name = TestSync.TestCollectionChangedName
    TestSync.resetCollection(name)
    TestSync.insertIntoSource(CountSmall, name)
    assert(TestSync.mongoSyncer.sync(name).head.acknowledged)
    val id = TestSync.mongoSyncer.source.dao(name).find().resultList().head.getObjectId("_id")
    TestSync.mongoSyncer.source.collection(name).updateOne(equal("_id", id), set("string", "Changed")).result()
    val result = TestSync.mongoSyncer.sync(name).head
    assert(result.acknowledged)
    assertEquals(result.exception, None)
    assertEquals(result.synced, 1)
    assertEquals(TestSync.mongoSyncer.target.dao(name).find(equal("_id", id)).resultList().head.getString("string"), "Changed")
    assertEquals(TestSync.targetCount(name), CountSmall.toLong)
    TestSync.resetCollection(name)
  }

  private val CustomIdCollection = "sync-test-custom-id"

  private def customIdDoc(idValue: org.mongodb.scala.bson.BsonValue, value: String) =
    org.mongodb.scala.bson.collection.immutable
      .Document("_id" -> new org.mongodb.scala.bson.ObjectId(), "customId" -> idValue, "value" -> org.mongodb.scala.bson.BsonString(value))

  test("custom idColumnName replaces documents whose _id differs between source and target") {
    TestSync.resetCollection(CustomIdCollection)
    try {
      val operation = MongoSyncOperation(CustomIdCollection, SyncDirection.SourceToTarget, idColumnName = "customId")
      TestSync.mongoSyncer.source
        .collection(CustomIdCollection)
        .insertMany(Seq(customIdDoc(BsonString("c1"), "v1"), customIdDoc(BsonString("c2"), "v2")))
        .result()
      // counterpart with the same id column value but another _id
      val existing = customIdDoc(BsonString("c1"), "old")
      TestSync.mongoSyncer.target.collection(CustomIdCollection).insertOne(existing).result()
      val first = operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head
      assertEquals(first.exception, None)
      assert(first.acknowledged)
      assertEquals(TestSync.targetCount(CustomIdCollection), 2L)
      def targetValue(id: String) = TestSync.mongoSyncer.target.dao(CustomIdCollection).find(equal("customId", id)).resultList().head.getString("value")
      assertEquals(targetValue("c1"), "v1")
      assertEquals(targetValue("c2"), "v2")
      def mongoId(db: dev.mongocamp.driver.mongodb.database.DatabaseProvider, id: String) =
        db.dao(CustomIdCollection).find(equal("customId", id)).resultList().head.getObjectId("_id")
      assertEquals(mongoId(TestSync.mongoSyncer.target, "c1"), existing.getObjectId("_id"), "an existing counterpart keeps its _id")
      assertEquals(mongoId(TestSync.mongoSyncer.target, "c2"), mongoId(TestSync.mongoSyncer.source, "c2"), "a new target document keeps the source _id")
      TestSync.mongoSyncer.source.collection(CustomIdCollection).updateOne(equal("customId", "c1"), set("value", "changed")).result()
      val second = operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head
      assertEquals(second.exception, None)
      assert(second.acknowledged)
      assertEquals(TestSync.targetCount(CustomIdCollection), 2L)
      assertEquals(targetValue("c1"), "changed")
      assertEquals(targetValue("c2"), "v2")
    }
    finally TestSync.resetCollection(CustomIdCollection)
  }

  test("id column with String and Int values syncs without exception") {
    TestSync.resetCollection(CustomIdCollection)
    try {
      val operation = MongoSyncOperation(CustomIdCollection, SyncDirection.SourceToTarget, idColumnName = "customId")
      TestSync.mongoSyncer.source.collection(CustomIdCollection).insertMany(Seq(customIdDoc(BsonString("s1"), "a"), customIdDoc(BsonInt32(7), "b"))).result()
      val result = operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head
      assertEquals(result.exception, None)
      assertEquals(result.synced, 2)
      assertEquals(TestSync.targetCount(CustomIdCollection), 2L)
      assertEquals(TestSync.mongoSyncer.target.dao(CustomIdCollection).find(equal("customId", 7)).resultList().head.getString("value"), "b")
      assertEquals(operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head.synced, 0)
    }
    finally TestSync.resetCollection(CustomIdCollection)
  }

  test("id column with Long and UUID values syncs without exception") {
    TestSync.resetCollection(CustomIdCollection)
    try {
      val operation = MongoSyncOperation(CustomIdCollection, SyncDirection.SourceToTarget, idColumnName = "customId")
      val uuid      = java.util.UUID.randomUUID()
      TestSync.mongoSyncer.source
        .collection(CustomIdCollection)
        .insertMany(Seq(customIdDoc(org.mongodb.scala.bson.BsonInt64(5000000000L), "l"), customIdDoc(new org.bson.BsonBinary(uuid), "u")))
        .result()
      val result = operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head
      assertEquals(result.exception, None)
      assertEquals(result.synced, 2)
      assertEquals(TestSync.targetCount(CustomIdCollection), 2L)
      assertEquals(operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head.synced, 0)
    }
    finally TestSync.resetCollection(CustomIdCollection)
  }

  test("custom id column matches counterparts when the number type differs (Int32 vs Int64)") {
    TestSync.resetCollection(CustomIdCollection)
    try {
      val operation = MongoSyncOperation(CustomIdCollection, SyncDirection.SourceToTarget, idColumnName = "customId")
      TestSync.mongoSyncer.source.collection(CustomIdCollection).insertOne(customIdDoc(BsonInt32(7), "new")).result()
      val existing = customIdDoc(org.mongodb.scala.bson.BsonInt64(7L), "old")
      TestSync.mongoSyncer.target.collection(CustomIdCollection).insertOne(existing).result()
      val result = operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head
      assertEquals(result.exception, None)
      assertEquals(TestSync.targetCount(CustomIdCollection), 1L)
      val doc = TestSync.mongoSyncer.target.dao(CustomIdCollection).find().resultList().head
      assertEquals(doc.getString("value"), "new")
      assertEquals(doc.getObjectId("_id"), existing.getObjectId("_id"))
    }
    finally TestSync.resetCollection(CustomIdCollection)
  }

  test("a null or missing id column value fails the sync with an exception") {
    TestSync.resetCollection(CustomIdCollection)
    try {
      val operation = MongoSyncOperation(CustomIdCollection, SyncDirection.SourceToTarget, idColumnName = "customId")
      TestSync.mongoSyncer.source.collection(CustomIdCollection).insertOne(customIdDoc(org.mongodb.scala.bson.BsonNull(), "n")).result()
      val result = operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head
      assert(result.exception.isDefined)
      assertEquals(TestSync.targetCount(CustomIdCollection), 0L)
    }
    finally TestSync.resetCollection(CustomIdCollection)
  }

  test("two way sync with a custom idColumnName transfers new documents both ways") {
    TestSync.resetCollection(CustomIdCollection)
    try {
      val operation = MongoSyncOperation(CustomIdCollection, SyncDirection.TwoWay, idColumnName = "customId")
      TestSync.mongoSyncer.source
        .collection(CustomIdCollection)
        .insertMany(Seq(customIdDoc(BsonString("a"), "1"), customIdDoc(BsonString("shared"), "s")))
        .result()
      TestSync.mongoSyncer.target
        .collection(CustomIdCollection)
        .insertMany(Seq(customIdDoc(BsonString("b"), "2"), customIdDoc(BsonString("shared"), "s")))
        .result()
      val results = operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target)
      assert(results.forall(_.exception.isEmpty), results.toString)
      assertEquals(TestSync.sourceCount(CustomIdCollection), 3L)
      assertEquals(TestSync.targetCount(CustomIdCollection), 3L)
      assert(operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).forall(_.synced == 0))
    }
    finally TestSync.resetCollection(CustomIdCollection)
  }

  // characterization test: already passes before the fix
  test("sync of unchanged collection reports 0 synced and no error") {
    val name = TestSync.TestCollectionChangedName
    TestSync.resetCollection(name)
    TestSync.insertIntoSource(CountSmall, name)
    TestSync.mongoSyncer.sync(name)
    val result = TestSync.mongoSyncer.sync(name).head
    assert(result.acknowledged)
    assertEquals(result.exception, None)
    assertEquals(result.synced, 0)
    TestSync.resetCollection(name)
  }

  test("Collection should be synced two way") {
    var result: MongoSyncResult = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowledged)
    TestSync.insertIntoSource(CountMedium, TestCollectionTwoWayName)
    result = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowledged)
    assertEquals(result.synced, 500)
    assertEquals(result.countBefore, 0)
    assertEquals(result.countAfter, 500)
    assertEquals(TestSync.targetCount(TestCollectionTwoWayName), 500L)
    result = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowledged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.synced, 0)

    TestSync.insertIntoSource(CountSmall, TestCollectionTwoWayName)
    result = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowledged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.countAfter, 505)
    assertEquals(result.synced, 5)
    assertEquals(TestSync.targetCount(TestCollectionTwoWayName), 505L)

    TestSync.insertIntoTarget(CountSmall, TestCollectionTwoWayName)
    assertEquals(TestSync.targetCount(TestCollectionTwoWayName), 510L)
    val resultList = TestSync.mongoSyncer.sync(TestCollectionTwoWayName)
    result = resultList.head
    assert(result.acknowledged)
    assertEquals(result.countBefore, 510)
    assertEquals(result.synced, 0)
    assertEquals(TestSync.sourceCount(TestCollectionTwoWayName), 510L)
  }

  private val BatchCollection = "sync-test-batches"

  private def runBatchSync(
    batchSize: Int,
    count: Int,
    sizes: java.util.concurrent.ConcurrentLinkedQueue[Int],
    configure: MongoSyncOperation => Unit = _ => ()
  ): MongoSyncResult = {
    TestSync.resetCollection(BatchCollection)
    val docs = (1 to count).map(
      i => org.mongodb.scala.bson.collection.immutable.Document("_id" -> new org.mongodb.scala.bson.ObjectId(), "n" -> i)
    )
    TestSync.mongoSyncer.source.collection(BatchCollection).insertMany(docs).result()
    val operation = MongoSyncOperation(BatchCollection, SyncDirection.SourceToTarget, batchSize = batchSize)
    operation.batchListener = size => sizes.add(size)
    configure(operation)
    operation.excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target).head
  }

  test("sync of more documents than one batch works and reports correct counts") {
    val sizes = new java.util.concurrent.ConcurrentLinkedQueue[Int]()
    try {
      val result = runBatchSync(100, 2500, sizes)
      assert(result.acknowledged)
      assertEquals(result.synced, 2500)
      assertEquals(result.countAfter, 2500)
      assertEquals(TestSync.targetCount(BatchCollection), 2500L)
    }
    finally TestSync.resetCollection(BatchCollection)
  }

  test("each batch issues a $in filter of at most batchSize ids") {
    val sizes = new java.util.concurrent.ConcurrentLinkedQueue[Int]()
    try {
      runBatchSync(100, 250, sizes)
      assertEquals(sizes.asScala.toList, List(100, 100, 50))
    }
    finally TestSync.resetCollection(BatchCollection)
  }

  private def lastSyncCount(db: dev.mongocamp.driver.mongodb.database.DatabaseProvider): Long =
    db.collection(BatchCollection).countDocuments(org.mongodb.scala.model.Filters.exists(MongoSyncOperation.SyncColumnLastSync)).result()

  test("all documents of a multi batch sync carry _lastSync on both sides (characterization)") {
    val sizes = new java.util.concurrent.ConcurrentLinkedQueue[Int]()
    try {
      val result = runBatchSync(100, 250, sizes)
      assertEquals(result.synced, 250)
      assertEquals(lastSyncCount(TestSync.mongoSyncer.source), 250L)
      assertEquals(lastSyncCount(TestSync.mongoSyncer.target), 250L)
    }
    finally TestSync.resetCollection(BatchCollection)
  }

  test("a failure in a later batch keeps the completed batches consistent and a rerun finishes the rest") {
    val sizes = new java.util.concurrent.ConcurrentLinkedQueue[Int]()
    try {
      val result = runBatchSync(
        100,
        250,
        sizes,
        operation => {
          var calls = 0
          operation.batchListener = size => {
            calls += 1
            sizes.add(size)
            if (calls == 2) throw new IllegalStateException("second batch failed")
          }
        }
      )
      assert(!result.acknowledged)
      assert(result.exception.exists(_.getMessage.contains("second batch failed")))
      assertEquals(TestSync.targetCount(BatchCollection), 100L)
      assertEquals(lastSyncCount(TestSync.mongoSyncer.source), 100L)
      assertEquals(lastSyncCount(TestSync.mongoSyncer.target), 100L)
      val rerun = MongoSyncOperation(BatchCollection, SyncDirection.SourceToTarget, batchSize = 100)
        .excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target)
        .head
      assert(rerun.acknowledged)
      assertEquals(rerun.synced, 150)
      assertEquals(rerun.countAfter, 250)
    }
    finally TestSync.resetCollection(BatchCollection)
  }

  test("code default of the sync log collection name matches reference.conf") {
    val fromReference = com.typesafe.config.ConfigFactory.parseResources("reference.conf").getString("dev.mongocamp.mongodb.sync.syncLogTableName")
    assertEquals(MongoSyncOperation.SyncLogTableNameDefault, fromReference)
    assertEquals(MongoSyncOperation.SyncLogTableNameDefault, "mongo-sync-log")
  }

  test("batchSize must be positive") {
    intercept[IllegalArgumentException](MongoSyncOperation(BatchCollection, batchSize = 0))
    intercept[IllegalArgumentException](MongoSyncOperation(BatchCollection, batchSize = -5))
  }

  test("sync log with an exception can be read back") {
    val dao    = TestSync.mongoSyncer.MongoSyncResultDAO
    val marker = "sync-log-exception-test"
    try {
      dao.insertOne(MongoSyncResult(marker, exception = Some(new RuntimeException("sync boom")))).result()
      val raw = TestSync.mongoSyncer.source.collection(MongoSyncOperation.SyncLogTableName).find(equal("collectionName", marker)).resultList().head
      assertEquals(raw.get("exception").get.asDocument().getString("message").getValue, "sync boom")
      val log = dao.find(equal("collectionName", marker)).resultList()
      assert(log.exists(_.exception.exists(_.getMessage.contains("sync boom"))))
    }
    finally dao.deleteMany(equal("collectionName", marker)).result()
  }

  test("sync log with an exception without message can be read back") {
    val dao    = TestSync.mongoSyncer.MongoSyncResultDAO
    val marker = "sync-log-exception-null-message-test"
    try {
      dao.insertOne(MongoSyncResult(marker, exception = Some(new RuntimeException()))).result()
      val log = dao.find(equal("collectionName", marker)).resultList()
      assertEquals(log.size, 1)
      assert(log.head.exception.isDefined)
      assertEquals(log.head.exception.get.getMessage, null)
    }
    finally dao.deleteMany(equal("collectionName", marker)).result()
  }

  test("sync log keeps the stored class name and distinguishes empty from missing message") {
    val dao                                         = TestSync.mongoSyncer.MongoSyncResultDAO
    val markers                                     = List("sync-log-class-name", "sync-log-empty-message")
    def stored(marker: String): StoredSyncException =
      dao.find(equal("collectionName", marker)).resultList().head.exception.get.asInstanceOf[StoredSyncException]
    try {
      dao.insertOne(MongoSyncResult(markers(0), exception = Some(new IllegalStateException("sync boom")))).result()
      dao.insertOne(MongoSyncResult(markers(1), exception = Some(new RuntimeException("")))).result()
      assertEquals(stored(markers(0)).className, Some("java.lang.IllegalStateException"))
      assertEquals(stored(markers(0)).getMessage, "sync boom")
      assertEquals(stored(markers(1)).getMessage, "")
    }
    finally
      markers.foreach(
        m => dao.deleteMany(equal("collectionName", m)).result()
      )
  }

  test("a stored exception written again keeps its original class name") {
    val dao                                         = TestSync.mongoSyncer.MongoSyncResultDAO
    val markers                                     = List("sync-log-roundtrip-1", "sync-log-roundtrip-2")
    def stored(marker: String): StoredSyncException =
      dao.find(equal("collectionName", marker)).resultList().head.exception.get.asInstanceOf[StoredSyncException]
    try {
      dao.insertOne(MongoSyncResult(markers(0), exception = Some(new IllegalStateException("round trip")))).result()
      val first = stored(markers(0))
      dao.insertOne(MongoSyncResult(markers(1), exception = Some(first))).result()
      val second = stored(markers(1))
      assertEquals(second.className, Some("java.lang.IllegalStateException"))
      assertEquals(second, first)
    }
    finally
      markers.foreach(
        m => dao.deleteMany(equal("collectionName", m)).result()
      )
  }

  test("StoredSyncException equality, copy and toString include the class name") {
    val a = new StoredSyncException(Some("a.A"), Some("m"))
    val b = new StoredSyncException(Some("b.B"), Some("m"))
    assertNotEquals(a, b)
    assertEquals(a, new StoredSyncException(Some("a.A"), Some("m")))
    assertEquals(a.hashCode(), new StoredSyncException(Some("a.A"), Some("m")).hashCode())
    assertEquals(a.copy("n").asInstanceOf[StoredSyncException].className, Some("a.A"))
    assertEquals(a.toString, "a.A: m")
    assertEquals(new StoredSyncException(Some("a.A"), None).toString, "a.A")
  }

  test("StoredSyncException equality is symmetric with MongoSyncException") {
    val stored = new StoredSyncException(Some("a.A"), Some("m"))
    val plain  = MongoSyncException("m")
    assertEquals(stored.equals(plain), plain.equals(stored))
    assert(!plain.equals(stored))
    assert(!stored.equals(plain))
    assert(plain.equals(MongoSyncException("m")))
  }

  test("sync log decodes exceptions stored as plain string, without message and with null message") {
    val dao                                                = TestSync.mongoSyncer.MongoSyncResultDAO
    val coll                                               = TestSync.mongoSyncer.source.collection(MongoSyncOperation.SyncLogTableName)
    val markers                                            = List("sync-log-raw-plain", "sync-log-raw-missing", "sync-log-raw-null")
    def raw(marker: String, exception: org.bson.BsonValue) =
      org.mongodb.scala.bson.collection.immutable.Document(
        "collectionName" -> marker,
        "syncDate"       -> new java.util.Date(),
        "acknowleged"    -> false,
        "synced"         -> -1,
        "countBefore"    -> -1,
        "countAfter"     -> -1,
        "syncTime"       -> -1L,
        "exception"      -> exception
      )
    def message(marker: String): String =
      dao.find(equal("collectionName", marker)).resultList().head.exception.get.getMessage
    try {
      coll
        .insertMany(
          List(
            raw(markers(0), org.mongodb.scala.bson.BsonString("plain")),
            raw(markers(1), org.mongodb.scala.bson.BsonDocument("className" -> "x")),
            raw(markers(2), org.mongodb.scala.bson.BsonDocument("message" -> org.mongodb.scala.bson.BsonNull()))
          )
        )
        .result()
      assertEquals(message(markers(0)), "plain")
      assertEquals(message(markers(1)), null)
      assertEquals(message(markers(2)), null)
    }
    finally
      markers.foreach(
        m => dao.deleteMany(equal("collectionName", m)).result()
      )
  }

  test("sync log reads the stored key acknowleged as acknowledged") {
    val dao      = TestSync.mongoSyncer.MongoSyncResultDAO
    val coll     = TestSync.mongoSyncer.source.collection(MongoSyncOperation.SyncLogTableName)
    val marker   = "sync-log-raw-acknowleged"
    val document = org.mongodb.scala.bson.collection.immutable.Document(
      "collectionName" -> marker,
      "syncDate"       -> new java.util.Date(),
      "acknowleged"    -> true,
      "synced"         -> 1,
      "countBefore"    -> 1,
      "countAfter"     -> 1,
      "syncTime"       -> 1L
    )
    try {
      coll.insertOne(document).result()
      val loaded = dao.find(equal("collectionName", marker)).resultList().head
      assertEquals(loaded.acknowledged, true)
    }
    finally dao.deleteMany(equal("collectionName", marker)).result()
  }
}
