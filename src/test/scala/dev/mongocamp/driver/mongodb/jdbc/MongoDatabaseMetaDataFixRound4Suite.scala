package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.ResultSet
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.model.Indexes
import scala.jdk.CollectionConverters._

// fix round 4: M4 (FILTER_CONDITION key order), M5 (views and time-series), M7 (compound text index columns)
class MongoDatabaseMetaDataFixRound4Suite extends BaseJdbcSuite {

  private val schema = "mongocamp-unit-test"

  private def dao(name: String) = TestDatabase.provider.dao(s"$schema$CollectionSeparator$name")

  private def withCollection[A](names: String*)(body: => A): A = {
    names.foreach(
      n => dao(n).drop().result()
    )
    try body
    finally
      names.foreach(
        n => dao(n).drop().result()
      )
  }

  private def readRows[A](resultSet: ResultSet)(read: ResultSet => A): List[A] = {
    val buffer = scala.collection.mutable.ListBuffer[A]()
    try
      while (resultSet.next()) buffer += read(resultSet)
    finally resultSet.close()
    buffer.toList
  }

  private def serverMajorVersion: Int = {
    val buildInfo: Document = TestDatabase.provider.runCommand(Document("buildInfo" -> 1)).result()
    buildInfo("versionArray").asArray().getValues.asScala.head.asNumber().intValue()
  }

  // ---- M4: FILTER_CONDITION keeps the key order of the partialFilterExpression

  private val filterKeys = List("zulu", "bravo", "yankee", "delta", "quebec", "alpha", "mike", "echo")

  test("getIndexInfo FILTER_CONDITION is the partialFilterExpression JSON in the server's key order (8 keys)") {
    withCollection("fix4_filter") {
      val d = dao("fix4_filter")
      d.insertOne(Document("zulu" -> 1)).result()
      val filter = new org.bson.BsonDocument()
      filterKeys.foreach(
        k => filter.put(k, new org.bson.BsonDocument("$exists", org.bson.BsonBoolean.TRUE))
      )
      d.createIndex(Indexes.ascending("zulu"), IndexOptions().name("zulu_partial").partialFilterExpression(filter)).result()

      val serverFilter = d.collection
        .listIndexes[Document]()
        .resultList()
        .map(_.toBsonDocument)
        .find(_.getString("name").getValue == "zulu_partial")
        .map(_.getDocument("partialFilterExpression"))
        .getOrElse(fail("partial index not found"))
      assertEquals(serverFilter.keySet().asScala.toList, filterKeys, "the server keeps the filter key order")

      val rows = readRows(connection.getMetaData.getIndexInfo(null, schema, "fix4_filter", false, false))(
        rs => (rs.getString("INDEX_NAME"), rs.getString("FILTER_CONDITION"))
      )
      assertEquals(rows.filter(_._1 == "zulu_partial").map(_._2), List(serverFilter.toJson))
    }
  }

  // ---- M5: views and time-series collections have no `_id_` index; views have no readable indexes

  // an own schema, so `table = null` sees only the collections of the test
  private val viewSchema = "mongocamp-fix4-views"

  private def withViewSchema[A](body: => A): A = {
    TestDatabase.provider.dropDatabase(viewSchema).result()
    try {
      TestDatabase.provider.dao(s"$viewSchema${CollectionSeparator}fix4_base").insertOne(Document("a" -> 1)).result()
      TestDatabase.provider.database(viewSchema).createView("fix4_view", "fix4_base", Seq.empty[org.bson.conversions.Bson]).result()
      body
    }
    finally TestDatabase.provider.dropDatabase(viewSchema).result()
  }

  test("getPrimaryKeys reports no primary key for a view") {
    withViewSchema {
      val tables = readRows(connection.getMetaData.getPrimaryKeys(null, viewSchema, null))(_.getString("TABLE_NAME"))
      assert(tables.contains("fix4_base"), tables.toString)
      assert(!tables.contains("fix4_view"), tables.toString)
      assert(!tables.exists(_.startsWith("system.")), tables.toString)
    }
  }

  test("getPrimaryKeys for the view by name returns no row") {
    withViewSchema {
      val rows = readRows(connection.getMetaData.getPrimaryKeys(null, viewSchema, "fix4_view"))(_.getString("PK_NAME"))
      assertEquals(rows, Nil)
    }
  }

  test("getIndexInfo with table null succeeds on a schema with a view and has no rows for the view") {
    withViewSchema {
      val rows = readRows(connection.getMetaData.getIndexInfo(null, viewSchema, null, false, false))(
        rs => (rs.getString("TABLE_NAME"), rs.getString("INDEX_NAME"))
      )
      assert(rows.contains(("fix4_base", "_id_")), rows.toString)
      assert(!rows.exists(_._1 == "fix4_view"), rows.toString)
      assert(!rows.exists(_._1.startsWith("system.")), rows.toString)
    }
  }

  test("getIndexInfo for the view by name returns no row instead of throwing") {
    withViewSchema {
      val rows = readRows(connection.getMetaData.getIndexInfo(null, viewSchema, "fix4_view", false, false))(_.getString("INDEX_NAME"))
      assertEquals(rows, Nil)
    }
  }

  test("getPrimaryKeys reports no primary key for a time-series collection, getIndexInfo with table null succeeds (MongoDB 5.0+)") {
    assume(serverMajorVersion >= 5, "time-series collections need MongoDB 5.0+")
    withViewSchema {
      TestDatabase.provider.createTimeSeriesCollection("fix4_ts", "ts", Some("meta"), None, viewSchema).result()
      val pkTables = readRows(connection.getMetaData.getPrimaryKeys(null, viewSchema, null))(_.getString("TABLE_NAME"))
      assert(pkTables.contains("fix4_base"), pkTables.toString)
      assert(!pkTables.contains("fix4_ts"), pkTables.toString)
      assert(!pkTables.exists(_.startsWith("system.")), pkTables.toString)

      val indexRows = readRows(connection.getMetaData.getIndexInfo(null, viewSchema, null, false, false))(
        rs => (rs.getString("TABLE_NAME"), rs.getString("INDEX_NAME"))
      )
      assert(indexRows.contains(("fix4_base", "_id_")), indexRows.toString)
      assert(!indexRows.contains(("fix4_ts", "_id_")), indexRows.toString)
      assert(!indexRows.exists(_._1.startsWith("system.")), indexRows.toString)
    }
  }

  // ---- M7: compound text index with a normal field before or after the text field

  private def textIndexColumns(collection: String, indexName: String): List[(Int, String)] =
    readRows(connection.getMetaData.getIndexInfo(null, schema, collection, false, false))(
      rs => (rs.getString("INDEX_NAME"), rs.getInt("ORDINAL_POSITION"), rs.getString("COLUMN_NAME"))
    )
      .filter(_._1 == indexName)
      .map(
        r => (r._2, r._3)
      )
      .sortBy(_._1)

  test("getIndexInfo lists a, then t for the text index {a: 1, t: text}") {
    withCollection("fix4_jdbc_text_lead") {
      dao("fix4_jdbc_text_lead").insertOne(Document("a" -> 1, "t" -> "x")).result()
      dao("fix4_jdbc_text_lead").createIndex(Indexes.compoundIndex(Indexes.ascending("a"), Indexes.text("t")), IndexOptions().name("a_t_text")).result()
      assertEquals(textIndexColumns("fix4_jdbc_text_lead", "a_t_text"), List((1, "a"), (2, "t")))
    }
  }

  test("getIndexInfo lists t, then z for the text index {t: text, z: 1}") {
    withCollection("fix4_jdbc_text_trail") {
      dao("fix4_jdbc_text_trail").insertOne(Document("t" -> "x", "z" -> 1)).result()
      dao("fix4_jdbc_text_trail").createIndex(Indexes.compoundIndex(Indexes.text("t"), Indexes.ascending("z")), IndexOptions().name("t_z_text")).result()
      assertEquals(textIndexColumns("fix4_jdbc_text_trail", "t_z_text"), List((1, "t"), (2, "z")))
    }
  }
}
