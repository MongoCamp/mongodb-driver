package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.ResultSet
import org.mongodb.scala.bson.collection.immutable.Document
import scala.jdk.CollectionConverters._

// fix round 5: views are reported as VIEW, system.* namespaces are hidden from getTables and getColumns, getTableTypes lists TABLE and VIEW
class MongoDatabaseMetaDataFixRound5Suite extends BaseJdbcSuite {

  // an own schema, so `table = null` / `%` sees only the collections of the test
  private val viewSchema = "mongocamp-fix5-views"

  private def withViewSchema[A](body: => A): A = {
    TestDatabase.provider.dropDatabase(viewSchema).result()
    try {
      TestDatabase.provider.dao(s"$viewSchema${CollectionSeparator}fix5_base").insertOne(Document("a" -> 1, "b" -> "x")).result()
      TestDatabase.provider.database(viewSchema).createView("fix5_view", "fix5_base", Seq.empty[org.bson.conversions.Bson]).result()
      body
    }
    finally TestDatabase.provider.dropDatabase(viewSchema).result()
  }

  private def readRows[A](resultSet: ResultSet)(read: ResultSet => A): List[A] = {
    val buffer = scala.collection.mutable.ListBuffer[A]()
    try
      while (resultSet.next()) buffer += read(resultSet)
    finally resultSet.close()
    buffer.toList
  }

  private def tables(types: Array[String]): List[(String, String)] =
    readRows(connection.getMetaData.getTables(null, viewSchema, "%", types))(
      rs => (rs.getString("TABLE_NAME"), rs.getString("TABLE_TYPE"))
    )

  private def serverMajorVersion: Int = {
    val buildInfo: Document = TestDatabase.provider.runCommand(Document("buildInfo" -> 1)).result()
    buildInfo("versionArray").asArray().getValues.asScala.head.asNumber().intValue()
  }

  test("getTableTypes returns TABLE and VIEW, ordered by TABLE_TYPE") {
    assertEquals(readRows(connection.getMetaData.getTableTypes)(_.getString("TABLE_TYPE")), List("TABLE", "VIEW"))
  }

  test("getTables reports a view with TABLE_TYPE VIEW and a collection with TABLE") {
    withViewSchema {
      val all = tables(null)
      assert(all.contains(("fix5_base", "TABLE")), all.toString)
      assert(all.contains(("fix5_view", "VIEW")), all.toString)
    }
  }

  test("getTables with types VIEW returns only the views") {
    withViewSchema {
      assertEquals(tables(Array("VIEW")), List(("fix5_view", "VIEW")))
      assertEquals(tables(Array("view")), List(("fix5_view", "VIEW")))
    }
  }

  test("getTables with types TABLE or COLLECTION does not return the view") {
    withViewSchema {
      assertEquals(tables(Array("TABLE")), List(("fix5_base", "TABLE")))
      assertEquals(tables(Array("collection")), List(("fix5_base", "TABLE")))
    }
  }

  test("getTables with types TABLE and VIEW, null or an empty array returns the collection and the view") {
    withViewSchema {
      val expected = List(("fix5_base", "TABLE"), ("fix5_view", "VIEW"))
      assertEquals(tables(Array("TABLE", "VIEW")).sorted, expected)
      assertEquals(tables(null).sorted, expected)
      assertEquals(tables(Array.empty[String]).sorted, expected)
    }
  }

  test("getTables lists no system.* namespace (system.views of a schema with a view)") {
    withViewSchema {
      val names = tables(null).map(_._1)
      assert(!names.exists(_.startsWith("system.")), names.toString)
    }
  }

  test("getColumns lists the columns of a view but nothing of system.*") {
    withViewSchema {
      val rows = readRows(connection.getMetaData.getColumns(null, viewSchema, "%", null))(
        rs => (rs.getString("TABLE_NAME"), rs.getString("COLUMN_NAME"))
      )
      assert(!rows.exists(_._1.startsWith("system.")), rows.toString)
      assert(rows.contains(("fix5_view", "a")), rows.toString)
      assert(rows.contains(("fix5_base", "a")), rows.toString)
    }
  }

  test("getTables lists a time-series collection as TABLE and hides its system.buckets namespace (MongoDB 5.0+)") {
    assume(serverMajorVersion >= 5, "time-series collections need MongoDB 5.0+")
    withViewSchema {
      TestDatabase.provider.createTimeSeriesCollection("fix5_ts", "ts", Some("meta"), None, viewSchema).result()
      val all = tables(null)
      assert(all.contains(("fix5_ts", "TABLE")), all.toString)
      assert(!all.exists(_._1.startsWith("system.")), all.toString)
    }
  }
}
