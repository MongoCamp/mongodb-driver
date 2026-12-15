package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb.server.LocalServer
import dev.mongocamp.driver.mongodb.sync.TestSync._
import dev.mongocamp.driver.mongodb.test.UniversityDatabase
import dev.mongocamp.driver.mongodb._
import munit.FunSuite
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Updates.set

class SyncSuite extends FunSuite {

  val CountSmall  = 5
  val CountMedium = 500

  override def beforeAll(): Unit =
    UniversityDatabase.LocalTestServer = LocalServer.fromPath("unit.test.local.mongo.server")

  override def afterAll(): Unit = {
    // #region sync-terminate
    TestSync.mongoSyncer.terminate()
    // #endregion sync-terminate
    UniversityDatabase.LocalTestServer.shutdown()
  }

  test("Collection should be synced from source to target") {
    var result: MongoSyncResult = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowleged)
    TestSync.insertIntoSource(CountMedium, TestCollectionSourceTargetName)
    // #region sync-run
    result = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowleged)
    assertEquals(result.synced, 500)
    assertEquals(result.countBefore, 0)
    assertEquals(result.countAfter, 500)
    // #endregion sync-run
    assertEquals(TestSync.targetCount(TestCollectionSourceTargetName), 500L)
    result = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowleged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.synced, 0)

    TestSync.insertIntoSource(CountSmall, TestCollectionSourceTargetName)
    result = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName).head
    assert(result.acknowleged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.countAfter, 505)
    assertEquals(result.synced, 5)
    assertEquals(TestSync.targetCount(TestCollectionSourceTargetName), 505L)

    TestSync.insertIntoTarget(CountSmall, TestCollectionSourceTargetName)
    assertEquals(TestSync.targetCount(TestCollectionSourceTargetName), 510L)
    val resultList = TestSync.mongoSyncer.sync(TestCollectionSourceTargetName)
    result = resultList.head
    assert(result.acknowleged)
    assertEquals(result.countBefore, 510)
    assertEquals(result.synced, 0)
    assertEquals(TestSync.sourceCount(TestCollectionSourceTargetName), 505L)
  }

  test("changed documents are replaced in target instead of failing with duplicate key") {
    val name = TestSync.TestCollectionChangedName
    TestSync.resetCollection(name)
    TestSync.insertIntoSource(CountSmall, name)
    assert(TestSync.mongoSyncer.sync(name).head.acknowleged)
    val id = TestSync.mongoSyncer.source.dao(name).find().resultList().head.getObjectId("_id")
    TestSync.mongoSyncer.source.collection(name).updateOne(equal("_id", id), set("string", "Changed")).result()
    val result = TestSync.mongoSyncer.sync(name).head
    assert(result.acknowleged)
    assertEquals(result.exception, None)
    assertEquals(result.synced, 1)
    assertEquals(TestSync.mongoSyncer.target.dao(name).find(equal("_id", id)).resultList().head.getString("string"), "Changed")
    assertEquals(TestSync.targetCount(name), CountSmall.toLong)
    TestSync.resetCollection(name)
  }

  // characterization test: already passes before the fix
  test("sync of unchanged collection reports 0 synced and no error") {
    val name = TestSync.TestCollectionChangedName
    TestSync.resetCollection(name)
    TestSync.insertIntoSource(CountSmall, name)
    TestSync.mongoSyncer.sync(name)
    val result = TestSync.mongoSyncer.sync(name).head
    assert(result.acknowleged)
    assertEquals(result.exception, None)
    assertEquals(result.synced, 0)
    TestSync.resetCollection(name)
  }

  test("Collection should be synced two way") {
    var result: MongoSyncResult = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowleged)
    TestSync.insertIntoSource(CountMedium, TestCollectionTwoWayName)
    result = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowleged)
    assertEquals(result.synced, 500)
    assertEquals(result.countBefore, 0)
    assertEquals(result.countAfter, 500)
    assertEquals(TestSync.targetCount(TestCollectionTwoWayName), 500L)
    result = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowleged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.synced, 0)

    TestSync.insertIntoSource(CountSmall, TestCollectionTwoWayName)
    result = TestSync.mongoSyncer.sync(TestCollectionTwoWayName).head
    assert(result.acknowleged)
    assertEquals(result.countBefore, 500)
    assertEquals(result.countAfter, 505)
    assertEquals(result.synced, 5)
    assertEquals(TestSync.targetCount(TestCollectionTwoWayName), 505L)

    TestSync.insertIntoTarget(CountSmall, TestCollectionTwoWayName)
    assertEquals(TestSync.targetCount(TestCollectionTwoWayName), 510L)
    val resultList = TestSync.mongoSyncer.sync(TestCollectionTwoWayName)
    result = resultList.head
    assert(result.acknowleged)
    assertEquals(result.countBefore, 510)
    assertEquals(result.synced, 0)
    assertEquals(TestSync.sourceCount(TestCollectionTwoWayName), 510L)
  }

  private val BatchCollection = "sync-test-batches"

  private def runBatchSync(batchSize: Int, count: Int, sizes: java.util.concurrent.ConcurrentLinkedQueue[Int]): MongoSyncResult = {
    TestSync.resetCollection(BatchCollection)
    try {
      val docs = (1 to count).map(i => org.mongodb.scala.bson.collection.immutable.Document("_id" -> new org.mongodb.scala.bson.ObjectId(), "n" -> i))
      TestSync.mongoSyncer.source.collection(BatchCollection).insertMany(docs).result()
      MongoSyncOperation.batchListener = size => sizes.add(size)
      MongoSyncOperation(BatchCollection, SyncDirection.SourceToTarget, batchSize = batchSize)
        .excecute(TestSync.mongoSyncer.source, TestSync.mongoSyncer.target)
        .head
    }
    finally MongoSyncOperation.batchListener = _ => ()
  }

  test("sync of more documents than one batch works and reports correct counts") {
    val sizes = new java.util.concurrent.ConcurrentLinkedQueue[Int]()
    try {
      val result = runBatchSync(100, 2500, sizes)
      assert(result.acknowleged)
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
      assertEquals(sizes.toArray.toList.map(_.asInstanceOf[Int]), List(100, 100, 50))
    }
    finally TestSync.resetCollection(BatchCollection)
  }

  test("batchSize must be positive") {
    intercept[IllegalArgumentException](MongoSyncOperation(BatchCollection, batchSize = 0))
    intercept[IllegalArgumentException](MongoSyncOperation(BatchCollection, batchSize = -5))
  }
}
