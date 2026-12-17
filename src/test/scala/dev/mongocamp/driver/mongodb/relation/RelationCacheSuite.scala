package dev.mongocamp.driver.mongodb.relation

import com.github.benmanes.caffeine.cache.Ticker
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.server.LocalServer
import dev.mongocamp.driver.mongodb.server.ServerConfig
import dev.mongocamp.driver.mongodb.test.TestDatabase.PersonDAO
import dev.mongocamp.driver.mongodb.test.TestDatabase.PersonDocumentDAO
import org.mongodb.scala.Document
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import scala.concurrent.duration._

class RelationCacheSuite extends munit.FunSuite {

  override def beforeEach(context: BeforeEach): Unit = RelationCache.relationCaching = new BoundedTtlRelationCache

  private val sameThread: java.util.concurrent.Executor = new java.util.concurrent.Executor {
    override def execute(command: Runnable): Unit = command.run()
  }

  test("deprecated DefaultRelationCache keeps its public cachedRelations map") {
    val cache = new DefaultRelationCache()
    cache.addCachedValue("k", "v")
    assert(cache.cachedRelations.contains("k"))
    assertEquals(cache.getCachedValue[String]("k"), "v")
    cache.removeCachedValue("k")
    assert(!cache.hasCachedValue("k"))
  }

  test("cache size stays bounded by maxEntries") {
    val cache = new BoundedTtlRelationCache(2, executor = sameThread)
    (1 to 50).foreach(i => cache.addCachedValue("k" + i, "v" + i))
    cache.cleanUp()
    assert(cache.estimatedSize <= 2L, cache.estimatedSize)
  }

  test("entries expire after ttl") {
    var now    = 0L
    val ticker = new Ticker { override def read(): Long = now }
    val cache  = new BoundedTtlRelationCache(10, 1.second, ticker, sameThread)
    cache.addCachedValue("a", "va")
    assert(cache.hasCachedValue("a"))
    now += 2.seconds.toNanos
    assert(!cache.hasCachedValue("a"))
    assertEquals(cache.getCachedValueOption[String]("a"), None)
  }

  test("concurrent put/get does not corrupt the cache") {
    val maxEntries = 100L
    val cache      = new BoundedTtlRelationCache(maxEntries)
    val pool       = Executors.newFixedThreadPool(8)
    val errors     = new java.util.concurrent.ConcurrentLinkedQueue[Throwable]()
    (1 to 8).foreach {
      t =>
        pool.submit(new Runnable {
          override def run(): Unit =
            try
              (1 to 10000).foreach {
                i =>
                  val key = "k" + ((i * t) % 500)
                  cache.addCachedValue(key, key)
                  cache.getCachedValueOption[String](key).foreach(v => assertEquals(v, key))
                  if (i % 7 == 0) cache.removeCachedValue(key)
              }
            catch { case e: Throwable => errors.add(e) }
        })
    }
    pool.shutdown()
    assert(pool.awaitTermination(60, TimeUnit.SECONDS))
    assert(errors.isEmpty, errors.peek())
    cache.cleanUp()
    assert(cache.estimatedSize <= maxEntries)
  }

  test("relationship id is stable and independent of hashCode") {
    val a = OneToOneRelationship(PersonDAO, "k")
    val b = OneToOneRelationship(PersonDAO, "k")
    assertEquals(a.id, b.id)
    assertEquals(
      a.id,
      "OneToOne:%s:%s:%s:%s:%s".format(System.identityHashCode(PersonDAO.relationProvider), PersonDAO.databaseName, PersonDAO.name, PersonDAO.elementClassName, "k")
    )
    assertNotEquals(a.id, OneToOneRelationship(PersonDAO, "other").id)
  }

  test("one-to-one and one-to-many on same dao and key do not share cache entries") {
    val one  = OneToOneRelationship(PersonDAO, "id", useCache = true)
    val many = OneToManyRelationship(PersonDAO, "id", useCache = true)
    assertNotEquals(one.id, many.id)
    many.relatedRecords(1)
    assert(one.relatedRecord(1).isDefined)
    one.relatedRecord(2)
    assertEquals(many.relatedRecords(2).size, 1)
  }

  test("useCache defaults to false") {
    assertEquals(OneToOneRelationship(PersonDAO, "id").useCache, false)
    assertEquals(OneToManyRelationship(PersonDAO, "id").useCache, false)
  }

  test("getCachedValueOption returns None for missing key") {
    val cache = new BoundedTtlRelationCache(10, executor = sameThread)
    assertEquals(cache.getCachedValueOption[String]("missing"), None)
    cache.addCachedValue("x", "y")
    assertEquals(cache.getCachedValueOption[String]("x"), Some("y"))
  }

  test("default relation cache is bounded") {
    assert(RelationCache.relationCaching.isInstanceOf[BoundedTtlRelationCache])
  }

  test("relations on equal database and collection names of two providers do not share cache entries") {
    val server = LocalServer(ServerConfig(port = freePort))
    val other  = DatabaseProvider(MongoConfig(PersonDocumentDAO.databaseName, port = server.serverConfig.port))
    try {
      val otherDao = new MongoDAO[Document](other, PersonDocumentDAO.name) {}
      assertEquals(otherDao.databaseName, PersonDocumentDAO.databaseName)
      otherDao.insertOne(Document("id" -> 1L, "name" -> "from-other-server")).result()
      val mine  = OneToOneRelationship(PersonDocumentDAO, "id", useCache = true)
      val yours = OneToOneRelationship(otherDao, "id", useCache = true)
      val first = mine.relatedRecord(1L).get.toBsonDocument.getString("name").getValue
      assertNotEquals(first, "from-other-server")
      assertEquals(yours.relatedRecord(1L).get.toBsonDocument.getString("name").getValue, "from-other-server")
      val manyMine  = OneToManyRelationship(PersonDocumentDAO, "id", useCache = true)
      val manyYours = OneToManyRelationship(otherDao, "id", useCache = true)
      assertEquals(manyMine.relatedRecords(1L).size, 1)
      assertEquals(manyYours.relatedRecords(1L).head.toBsonDocument.getString("name").getValue, "from-other-server")
    }
    finally {
      other.closeClient()
      server.shutdown()
    }
  }

  test("two daos with different element types on one collection do not share cache entries") {
    val asDocument = OneToOneRelationship(PersonDocumentDAO, "id", useCache = true)
    val asPerson   = OneToOneRelationship(PersonDAO, "id", useCache = true)
    assert(asDocument.relatedRecord(1L).isDefined)
    assertEquals(asPerson.relatedRecord(1L).map(_.id), Some(1L))
    val manyDocument = OneToManyRelationship(PersonDocumentDAO, "id", useCache = true)
    val manyPerson   = OneToManyRelationship(PersonDAO, "id", useCache = true)
    assertEquals(manyDocument.relatedRecords(2L).size, 1)
    assertEquals(manyPerson.relatedRecords(2L).map(_.id), List(2L))
  }

  // characterization
  test("same provider and dao still hit the cache") {
    val relation = OneToOneRelationship(PersonDAO, "id", useCache = true)
    val key      = "%s_%s".format(relation.id, 3L)
    RelationCache.relationCaching.removeCachedValue(key)
    relation.relatedRecord(3L)
    assert(RelationCache.relationCaching.hasCachedValue(key))
    val again = OneToOneRelationship(PersonDAO, "id", useCache = true)
    assertEquals(again.id, relation.id)
  }

  private def freePort: Int = {
    val socket = new java.net.ServerSocket(0)
    try socket.getLocalPort
    finally socket.close()
  }
}
