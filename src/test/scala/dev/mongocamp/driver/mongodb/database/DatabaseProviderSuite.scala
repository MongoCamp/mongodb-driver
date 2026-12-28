package dev.mongocamp.driver.mongodb.database

import better.files.Resource
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.Document
import org.mongodb.scala.MongoClient

class DatabaseProviderSuite extends BasePersonSuite {

  test("must evaluate databaseNames") {
    val names = provider.databaseNames
    assert(names.contains("mongocamp-unit-test"))
  }

  test("must evaluate collectionNames") {
    val names = provider.collectionNames()
    assert(names.contains("people"))
  }

  test("must evaluate mongo-dao by name") {
    // #region document-dao
    val dao         = provider.dao("people")
    val count: Long = dao.count().result()
    // #endregion document-dao
    assertEquals(count, 200L)
  }

  test("must evaluate mongo-dao by name in different database") {
    val dao          = provider.dao("mongocamp-unit-test-2:people")
    val databaseName = dao.databaseName
    assertEquals(databaseName, "mongocamp-unit-test-2")
    assertEquals(dao.name, "people")
    provider.dropDatabase(databaseName).result()

    dao.importJsonFile(Resource.getUrl("json/people.json")).result()
    val count: Long = dao.count().result()
    assertEquals(count, 200L)
  }

  test("DocumentDao uses the provider it was constructed with") {
    val other = DatabaseProvider(MongoConfig("other_db_for_dao_test"))
    try {
      val dao = new provider.DocumentDao(other, "dao_provider_test")
      assertEquals(dao.databaseName, "other_db_for_dao_test")
      assertEquals(dao.collection.namespace.getDatabaseName, "other_db_for_dao_test")
    }
    finally other.closeClient()
  }

  test("must evaluate buildInfo") {
    val result: Document = provider.runCommand(Map("buildInfo" -> 1)).result()
    val double: Double   = result.getDouble("ok")
    assertEquals(double, 1.0)
  }

  test("must evaluate collection status") {
    val status: Option[CollectionStatus] = provider.collectionStatus("people").resultOption()
    assertEquals(status.isDefined, true)
    assertEquals(status.get.ns, "mongocamp-unit-test.people")
  }

  test("must add ChangeObserver") {
    val observer = ChangeObserver(consumeDatabaseChanges)
    provider.addChangeObserver(observer)
  }

  test("must evaluate topologyType") {
    val topologyType: TopologyType.TopologyType = provider.topologyType().result()
    assertEquals(topologyType, TopologyType.Standalone)
  }

  private class CountingProvider extends DatabaseProvider(MongoConfig("counting_provider_test")) {
    val created                                        = new AtomicInteger(0)
    val clients                                        = new ConcurrentLinkedQueue[MongoClient]()
    override protected def createClient(): MongoClient = {
      created.incrementAndGet()
      Thread.sleep(20)
      val c = super.createClient()
      clients.add(c)
      c
    }
    def closeAll(): Unit = {
      closeClient()
      clients.forEach(_.close())
    }
  }

  test("concurrent client access creates exactly one MongoClient") {
    val p = new CountingProvider
    try {
      val threads = 16
      val ready   = new CountDownLatch(threads)
      val start   = new CountDownLatch(1)
      val seen    = new ConcurrentLinkedQueue[Int]()
      val workers = (1 to threads).map {
        _ =>
          val t = new Thread(new Runnable {
            override def run(): Unit = {
              ready.countDown()
              start.await()
              seen.add(System.identityHashCode(p.client))
            }
          })
          t.start()
          t
      }
      assert(ready.await(10, TimeUnit.SECONDS))
      start.countDown()
      workers.foreach(
        (w: Thread) => w.join(10000)
      )
      assert(
        workers.forall(
          (w: Thread) => !w.isAlive
        )
      )
      assertEquals(p.created.get(), 1)
      assertEquals(seen.size(), threads)
    }
    finally p.closeAll()
  }

  test("closeClient on a provider that never created a client does not create one") {
    val p = new CountingProvider
    p.closeClient()
    assertEquals(p.created.get(), 0)
    assert(p.isClosed)
  }

  test("closeForever prevents the creation of a new client") {
    val p = new CountingProvider
    try {
      val dao = p.dao("people")
      dao.collection
      p.closeForever()
      intercept[IllegalStateException](p.client)
      intercept[IllegalStateException](dao.collection)
      assertEquals(p.created.get(), 1)
      p.closeForever()
    }
    finally p.closeAll()
  }

  test("provider can be used again after closeClient (characterization)") {
    val p = new CountingProvider
    try {
      p.client
      p.closeClient()
      assert(p.isClosed)
      p.client
      assertEquals(p.created.get(), 2)
    }
    finally p.closeAll()
  }

  private def runConcurrently[T](threads: Int)(body: => T): List[T] = {
    val ready   = new CountDownLatch(threads)
    val start   = new CountDownLatch(1)
    val results = new ConcurrentLinkedQueue[T]()
    val workers = (1 to threads).map {
      _ =>
        val t = new Thread(new Runnable {
          override def run(): Unit = {
            ready.countDown()
            start.await()
            results.add(body)
          }
        })
        t.start()
        t
    }
    assert(ready.await(10, TimeUnit.SECONDS))
    start.countDown()
    workers.foreach(
      (w: Thread) => w.join(10000)
    )
    assert(
      workers.forall(
        (w: Thread) => !w.isAlive
      )
    )
    results.toArray.toList.asInstanceOf[List[T]]
  }

  test("concurrent dao() calls return one stable instance (characterization)") {
    val p = new CountingProvider
    try {
      val results = runConcurrently(8)(System.identityHashCode(p.dao("x")))
      assertEquals(results.size, 8)
      assertEquals(results.toSet.size, 1)
    }
    finally p.closeAll()
  }

  test("concurrent database() calls return one stable instance (characterization)") {
    val p = new CountingProvider
    try {
      val results = runConcurrently(8)(System.identityHashCode(p.database("y")))
      assertEquals(results.size, 8)
      assertEquals(results.toSet.size, 1)
    }
    finally p.closeAll()
  }

  private def unknownCommitResult(): com.mongodb.MongoException = {
    val ex = new com.mongodb.MongoException("unknown commit result")
    ex.addLabel(com.mongodb.MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL)
    ex
  }

  test("commit is retried on UnknownTransactionCommitResult") {
    var blocks  = 0
    var commits = 0
    var aborts  = 0
    val result  = DatabaseProvider.runTransaction({ blocks += 1; 42 }, { commits += 1; if (commits == 1) throw unknownCommitResult() }, aborts += 1, 3)
    assertEquals(result, 42)
    assertEquals(commits, 2)
    assertEquals(aborts, 0)
    assertEquals(blocks, 1)
  }

  test("commit retries are limited") {
    var blocks  = 0
    var commits = 0
    var aborts  = 0
    intercept[com.mongodb.MongoException](
      DatabaseProvider.runTransaction[Int]({ blocks += 1; 1 }, { commits += 1; throw unknownCommitResult() }, aborts += 1, 3)
    )
    assertEquals(commits, 4)
    assertEquals(aborts, 0)
    assertEquals(blocks, 1)
  }

  test("other commit errors are not retried") {
    var blocks  = 0
    var commits = 0
    var aborts  = 0
    intercept[com.mongodb.MongoException](
      DatabaseProvider.runTransaction[Int]({ blocks += 1; 1 }, { commits += 1; throw new com.mongodb.MongoException("other") }, aborts += 1, 3)
    )
    assertEquals(commits, 1)
    assertEquals(aborts, 0)
    assertEquals(blocks, 1)
  }

  test("used provider survives serialization") {
    val used = DatabaseProvider.fromPath(configPath = "unit.test.mongo")
    try {
      val expected = used.dao("people").count().result()
      val bytes    = new java.io.ByteArrayOutputStream()
      val out      = new java.io.ObjectOutputStream(bytes)
      out.writeObject(used)
      out.close()
      // resolve classes through the test classloader: under sbt's layered classloaders the default loader does not see the driver jars
      val in = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray)) {
        override protected def resolveClass(desc: java.io.ObjectStreamClass): Class[?] =
          try Class.forName(desc.getName, false, classOf[DatabaseProvider].getClassLoader)
          catch { case _: ClassNotFoundException => super.resolveClass(desc) }
      }
      val copy = in.readObject().asInstanceOf[DatabaseProvider]
      try assertEquals(copy.dao("people").count().result(), expected)
      finally copy.closeClient()
    }
    finally used.closeClient()
  }

  test("commit is not retried with commitRetries 0") {
    var commits = 0
    intercept[com.mongodb.MongoException](DatabaseProvider.runTransaction[Int](1, { commits += 1; throw unknownCommitResult() }, (), 0))
    assertEquals(commits, 1)
  }

  test("commit with TransientTransactionError only is not retried and the block is not run again") {
    var blocks  = 0
    var commits = 0
    var aborts  = 0
    val error   = new com.mongodb.MongoException("transient")
    error.addLabel(com.mongodb.MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL)
    intercept[com.mongodb.MongoException](DatabaseProvider.runTransaction[Int]({ blocks += 1; 1 }, { commits += 1; throw error }, aborts += 1, 3))
    assertEquals(commits, 1)
    assertEquals(blocks, 1)
    assertEquals(aborts, 0)
  }

  test("commit is not retried on MongoExecutionTimeoutException even with the label") {
    var commits = 0
    val error   = new com.mongodb.MongoExecutionTimeoutException(50, "max time expired")
    error.addLabel(com.mongodb.MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL)
    intercept[com.mongodb.MongoExecutionTimeoutException](DatabaseProvider.runTransaction[Int](1, { commits += 1; throw error }, (), 3))
    assertEquals(commits, 1)
  }

}
