package dev.mongocamp.driver.mongodb.database

import dev.mongocamp.driver.mongodb._
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import munit.FunSuite
import org.mongodb.scala.ReadPreference
import org.mongodb.scala.WriteConcern
import scala.jdk.CollectionConverters._

class DaoCacheSuite extends FunSuite {

  private val CollectionName = "dao-cache-collection"

  // own provider per test: closeClient must not disturb the shared provider of the other suites
  private def withProvider[T](block: DatabaseProvider => T): T = {
    val provider = DatabaseProvider.fromPath(configPath = "unit.test.mongo")
    try block(provider)
    finally provider.closeClient()
  }

  test("must return the same collection while the client is open") {
    withProvider {
      provider =>
        val dao = provider.dao(CollectionName)
        assert(dao.collection eq dao.collection)
    }
  }

  test("must return a collection of the new client after closeClient") {
    withProvider {
      provider =>
        val dao      = provider.dao(CollectionName)
        val old      = dao.collection
        val oldCount = dao.count().result()
        provider.closeClient()
        val current = dao.collection
        assert(current ne old)
        assertEquals(dao.count().result(), oldCount)
    }
  }

  test("must keep a dao working that is held across closeClient") {
    withProvider {
      provider =>
        val dao = provider.dao(CollectionName)
        assertEquals(dao.count().result(), 0L)
        provider.closeClient()
        assert(provider.isClosed)
        assertEquals(dao.count().result(), 0L)
        assert(!provider.isClosed)
        provider.closeClient()
        assertEquals(dao.count().result(), 0L)
    }
  }

  test("must not return a collection of a closed client after closeClient returned") {
    withProvider {
      provider =>
        val threads       = 16
        val dao           = provider.dao(CollectionName)
        val old           = dao.collection
        val generation    = provider.clientGeneration
        val started       = new CountDownLatch(threads)
        val closeReturned = new CountDownLatch(1)
        val finished      = new CountDownLatch(threads)
        val failures      = new ConcurrentLinkedQueue[String]()

        val workers = (0 until threads).map(
          index =>
            new Thread(
              () =>
                {
                  try {
                    started.countDown()
                    // the race phase: errors of operations on the closing client are allowed
                    while (closeReturned.getCount > 0) {
                      try {
                        dao.collection
                        dao.count().result()
                      }
                      catch {
                        case _: Exception => ()
                      }
                    }
                    // after closeClient returned: only the new client may be used
                    val current = dao.collection
                    if (current eq old) failures.add(s"worker $index got the collection of the closed client")
                    if (dao.count().result() != 0L) failures.add(s"worker $index got an unexpected count")
                    ()
                  }
                  catch {
                    case e: Throwable =>
                      failures.add(s"worker $index failed: $e")
                      ()
                  }
                  finally finished.countDown()
                }: Unit,
              s"dao-cache-worker-$index"
            )
        )
        // daemon threads, so that a failing test cannot keep the JVM alive
        workers.foreach(_.setDaemon(true))
        try {
          workers.foreach(_.start())
          assert(started.await(1, TimeUnit.MINUTES))
          provider.closeClient()
          assert(provider.clientGeneration > generation)
          closeReturned.countDown()
          assert(finished.await(2, TimeUnit.MINUTES))
          assertEquals(failures.asScala.toList, List.empty[String])
        }
        finally {
          // release workers still in the race phase, then wait for them
          closeReturned.countDown()
          workers.foreach(_.join(TimeUnit.SECONDS.toMillis(30)))
        }
    }
  }

  test("must bound the cache of the collection daos") {
    withProvider {
      provider =>
        provider.withDaoCacheSize(100)
        (0 until 1000).foreach(
          i => provider.dao("dao-cache-c" + i)
        )
        assert(provider.cachedCollectionNames().size <= 100, provider.cachedCollectionNames().size)
    }
  }

  test("must return the same dao while it is cached and clear the cache on closeClient") {
    withProvider {
      provider =>
        provider.withDaoCacheSize(100)
        val dao = provider.dao("dao-cache-same")
        assert(dao eq provider.dao("dao-cache-same"))
        assert(provider.cachedCollectionNames().contains("dao-cache-same"))
        provider.closeClient()
        assert(provider.cachedCollectionNames().isEmpty)
    }
  }

  test("must follow setDefaultDatabaseName for an unqualified collection name") {
    withProvider {
      provider =>
        val first  = provider.DefaultDatabaseName
        val second = "dao-cache-other-database"
        val dao    = provider.dao("dao-cache-x")
        assertEquals(dao.collection.namespace.getDatabaseName, first)
        provider.setDefaultDatabaseName(second)
        assertEquals(dao.collection.namespace.getDatabaseName, second)
        provider.setDefaultDatabaseName(first)
        assertEquals(dao.collection.namespace.getDatabaseName, first)
    }
  }

  test("must keep the database of a qualified collection name after setDefaultDatabaseName") {
    withProvider {
      provider =>
        val dao = provider.dao("dao-cache-fixed-database:dao-cache-x")
        assertEquals(dao.collection.namespace.getDatabaseName, "dao-cache-fixed-database")
        provider.setDefaultDatabaseName("dao-cache-other-database")
        assertEquals(dao.collection.namespace.getDatabaseName, "dao-cache-fixed-database")
    }
  }

  test("databaseName and toString follow setDefaultDatabaseName for an unqualified collection name") {
    withProvider {
      provider =>
        val first  = provider.DefaultDatabaseName
        val second = "dao-cache-other-database"
        val dao    = provider.dao("dao-cache-name-x")
        try {
          assertEquals(dao.databaseName, first)
          provider.setDefaultDatabaseName(second)
          assertEquals(dao.databaseName, second)
          assert(dao.toString.startsWith(second + ":"), dao.toString)
        }
        finally provider.setDefaultDatabaseName(first)
    }
  }

  test("collectionStatus of a qualified collection name reports that collection") {
    withProvider {
      provider =>
        val databaseName = "dao-cache-status-database"
        val dao          = provider.dao(s"$databaseName:dao-cache-status-x")
        try {
          dao.drop().result()
          dao.insertOne(org.mongodb.scala.Document("a" -> 1)).result()
          dao.insertOne(org.mongodb.scala.Document("a" -> 2)).result()
          dao.insertOne(org.mongodb.scala.Document("a" -> 3)).result()
          val status = dao.collectionStatus.result()
          assertEquals(status.count, 3L)
          assertEquals(status.ns, s"$databaseName.dao-cache-status-x")
        }
        finally provider.dropDatabase(databaseName).result()
    }
  }

  test("must not store a derived collection") {
    withProvider {
      provider =>
        val dao     = provider.dao(CollectionName)
        val plain   = dao.collection
        val derived = plain.withReadPreference(ReadPreference.secondaryPreferred()).withWriteConcern(WriteConcern.MAJORITY)
        assert(derived ne plain)
        assert(dao.collection eq plain)
        assertEquals(dao.collection.readPreference, plain.readPreference)
        assertNotEquals(dao.collection.readPreference, ReadPreference.secondaryPreferred())
    }
  }

}
