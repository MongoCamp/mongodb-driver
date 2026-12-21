package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.schema.SchemaExplorer
import dev.mongocamp.driver.mongodb.test.TestDatabase
import com.mongodb.event.CommandFailedEvent
import com.mongodb.event.CommandListener
import com.mongodb.event.CommandStartedEvent
import com.mongodb.event.CommandSucceededEvent
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import java.sql.ResultSet
import java.util.concurrent.ConcurrentLinkedQueue
import org.bson.BsonDocument
import org.bson.conversions.Bson
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.Document
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._

class MongoDatabaseMetaDataColumnsSuite extends BaseJdbcSuite {

  private val suffix = System.nanoTime().toString
  private val table  = s"columns_sample_$suffix"
  private val dao    = TestDatabase.provider.dao(table)

  private def metaData(sampleSize: Option[Int]): MongoDatabaseMetaData =
    new MongoDatabaseMetaData(connection.asInstanceOf[MongoJdbcConnection]) {
      override private[jdbc] def schemaSampleSize: Option[Int] = sampleSize
    }

  private def columns(md: MongoDatabaseMetaData, tableName: String): List[(String, String, Int)] = {
    val rs: ResultSet = md.getColumns(null, "mongocamp-unit-test", tableName, null)
    val buffer        = ArrayBuffer[(String, String, Int)]()
    while (rs.next()) buffer += ((rs.getString("COLUMN_NAME"), rs.getString("TYPE_NAME"), rs.getInt("ORDINAL_POSITION")))
    buffer.toList
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    dao.drop().result()
    val documents = (1 to 5000).map(
      i => if (i == 5000) Document("i" -> i, "name" -> s"n$i", "rare" -> "x") else Document("i" -> i, "name" -> s"n$i")
    )
    dao.insertMany(documents).result()
  }

  override def afterAll(): Unit = {
    dao.drop().result()
    super.afterAll()
  }

  test("getColumns with sample size 100 returns the common columns and runs no count query") {
    val commands = new ConcurrentLinkedQueue[(String, BsonDocument)]()
    val listener = new CommandListener {
      override def commandStarted(event: CommandStartedEvent): Unit     = commands.add(event.getCommandName -> event.getCommand.clone())
      override def commandSucceeded(event: CommandSucceededEvent): Unit = {}
      override def commandFailed(event: CommandFailedEvent): Unit       = {}
    }
    val listenedConnection = new MongoJdbcConnection(DatabaseProvider(TestDatabase.provider.config.copy(commandListener = List(listener))))
    try {
      val md = new MongoDatabaseMetaData(listenedConnection) {
        override private[jdbc] def schemaSampleSize: Option[Int] = Some(100)
      }
      commands.clear()
      val cols = columns(md, table).map(_._1)
      assert(Set("_id", "i", "name").subsetOf(cols.toSet))
      assert(!commands.asScala.exists(_._1 == "count"), commands.asScala.map(_._1).toString)
      val aggregates = commands.asScala.filter(c => c._1 == "aggregate" && c._2.getString("aggregate").getValue == table).toList
      assertEquals(aggregates.size, 1, commands.asScala.map(_._1).toString)
      assert(aggregates.head._2.getArray("pipeline").get(0).asDocument().containsKey("$sample"))
    }
    finally listenedConnection.close()
  }

  test("the pipeline of getColumns starts with a $sample stage of the configured size") {
    val captured = ArrayBuffer[Seq[Bson]]()
    val old      = SchemaExplorer.pipelineListener
    SchemaExplorer.pipelineListener = p => captured += p
    try columns(metaData(Some(100)), table)
    finally SchemaExplorer.pipelineListener = old
    assertEquals(captured.size, 1)
    val head = captured.head.head.toBsonDocument(classOf[org.bson.BsonDocument], org.mongodb.scala.MongoClient.DEFAULT_CODEC_REGISTRY)
    assert(head.containsKey("$sample"))
    assertEquals(head.getDocument("$sample").getInt32("size").getValue, 100)
  }

  test("characterization sample size None analyses every document and finds the rare field of document 5000") {
    val cols = columns(metaData(None), table).map(_._1)
    assert(cols.contains("rare"))
    assertEquals(cols.toSet, Set("_id", "i", "name", "rare"))
  }

  test("characterization a collection smaller than the sample gets exactly the same rows") {
    val unsampled = columns(metaData(None), "people")
    val sampled   = columns(metaData(Some(1000)), "people")
    assertEquals(unsampled.size, 20)
    assertEquals(sampled, unsampled)
    // ordinals are 1..n in the order of the rows and every column appears once
    assertEquals(unsampled.map(_._3), (1 to 20).toList)
    assertEquals(unsampled.map(_._1).distinct.size, 20)
  }

  test("the default sample size of reference.conf is 1000") {
    assertEquals(new MongoDatabaseMetaData(connection.asInstanceOf[MongoJdbcConnection]).schemaSampleSize, Some(1000))
  }

  test("sampleSizeFrom maps zero and negative values to None, keeps positive values and falls back to 1000 on a config error") {
    assertEquals(MongoDatabaseMetaData.sampleSizeFrom(0), None)
    assertEquals(MongoDatabaseMetaData.sampleSizeFrom(-5), None)
    assertEquals(MongoDatabaseMetaData.sampleSizeFrom(500), Some(500))
    assertEquals(MongoDatabaseMetaData.sampleSizeFrom(throw new com.typesafe.config.ConfigException.Missing("x")), Some(1000))
  }
}
