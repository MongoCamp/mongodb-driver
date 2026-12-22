package dev.mongocamp.driver.mongodb

import better.files.Resource
import ch.qos.logback.classic.{ Logger => LogbackLogger }
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.Level
import ch.qos.logback.core.read.ListAppender
import dev.mongocamp.driver.mongodb.database.CompactResult
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.test.TestDatabase.BookDAO
import java.text.SimpleDateFormat
import java.util.Date
import munit.FunSuite
import org.slf4j.LoggerFactory
import scala.concurrent.duration._

class CompactSuite extends FunSuite {
  // compacting a whole database takes long on a slow test server (e.g. MongoDB 4.4 in a Docker VM)
  override val munitTimeout: Duration = 5.minutes

  val DateFormat = new SimpleDateFormat("yyyy-MM-dd")
  val From: Date = DateFormat.parse("2000-01-01")

  override def beforeAll(): Unit = {
    super.beforeAll()
    BookDAO.drop().result()
    BookDAO.importJsonFile(Resource.getUrl("json/books.json")).result()
    val stats = BookDAO.collectionStatus.result()
    assertEquals(stats.count, 431L)
  }

  test("compact single collection") {
    val count: Option[CompactResult] = BookDAO.compact.result()
    assertEquals(count.isDefined, true)
    assertEquals(count.get.bytesFreed >= 0L, true)
  }

  test("compact complete database") {
    val count: List[CompactResult] = TestDatabase.provider.compactDatabase()
    assertEquals(count.nonEmpty, true)
    assertEquals(count.head.bytesFreed >= 0L, true)
  }

  test("compact all databases in scope") {
    val count: List[CompactResult] = TestDatabase.provider.compact()
    assertEquals(count.nonEmpty, true)
    assertEquals(count.head.bytesFreed >= 0L, true)
  }

  test("compactDatabase compacts the collections of the given database") {
    val otherDatabase = "mongocamp-unit-test-compact-other"
    val collection    = "only_in_other_database"
    try {
      TestDatabase.provider.database(otherDatabase).getCollection(collection).insertOne(org.mongodb.scala.Document("a" -> 1)).result()
      assert(!TestDatabase.provider.collectionNames().contains(collection))
      val results = TestDatabase.provider.compactDatabase(otherDatabase)
      assertEquals(results.map(_.collectionName), List(s"$otherDatabase:$collection"))
    }
    finally TestDatabase.provider.dropDatabase(otherDatabase).result()
  }

  test("compactDatabase logs and skips a collection whose compact command fails") {
    val viewName = "compact_suite_view"
    val logger   = LoggerFactory.getLogger(classOf[dev.mongocamp.driver.mongodb.database.DatabaseProvider]).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]()
    val oldLevel = logger.getLevel
    try {
      TestDatabase.provider.database().getCollection(viewName).drop().result()
      TestDatabase.provider.database().createView(viewName, "books", Seq.empty[org.bson.conversions.Bson]).result()
      appender.start()
      logger.setLevel(Level.DEBUG)
      logger.addAppender(appender)
      val results = TestDatabase.provider.compactDatabase()
      assert(results.nonEmpty)
      val messages = (0 until appender.list.size()).map(appender.list.get(_)).filter(_.getLevel == Level.DEBUG).map(_.getFormattedMessage)
      assert(messages.exists(_.startsWith(s"compact of collection '$viewName' in database '")), messages.toString)
    }
    finally {
      logger.detachAppender(appender)
      logger.setLevel(oldLevel)
      TestDatabase.provider.database().getCollection(viewName).drop().result()
    }
  }
}
