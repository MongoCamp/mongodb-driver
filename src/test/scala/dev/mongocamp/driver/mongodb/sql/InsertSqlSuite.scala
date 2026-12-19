package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.GenericObservable
import org.mongodb.scala.documentToUntypedDocument
import scala.jdk.CollectionConverters._

class InsertSqlSuite extends BasePersonSuite {

  test("insert") {
    val dao = TestDatabase.provider.dao("table_name")
    dao.drop().resultList()
    val queryConverter = MongoSqlQueryHolder("INSERT INTO table_name (column1, column2, column3) VALUES ('value1', 123, '2022-01-01T00:00:00.000Z');")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    assertNotEquals(selectResponse.head.get("insertedIds"), null)
    val documents = dao.find().resultList()
    assertEquals(documents.size, 1)
    assertEquals(documents.head.getString("column1"), "value1")
    assertEquals(documents.head.getLong("column2").toLong, 123L)
  }

  test("insert 2 rows") {
    val dao = TestDatabase.provider.dao("table_name")
    dao.drop().resultList()
    val queryConverter = MongoSqlQueryHolder(
      "INSERT INTO table_name (column1, column2, column3) VALUES ('value1', 123, '2022-01-01T00:00:00.000Z'), ('value2', 456, '2022-02-01T00:00:00.000Z');"
    )
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    assertNotEquals(selectResponse.head.get("insertedIds"), null)
    val documents = dao.find().resultList()
    assertEquals(documents.size, 2)
    assertEquals(documents.head.getString("column1"), "value1")
    assertEquals(documents.head.getLong("column2").toLong, 123L)
  }

  test("insert not named") {
    var errorCaught = false
    try {
      val dao = TestDatabase.provider.dao("table_name")
      dao.drop().resultList()
      MongoSqlQueryHolder("INSERT INTO table_name VALUES ('value1', 123, '2022-01-01T00:00:00.000Z');")
    }
    catch {
      case e: Exception =>
        assertEquals(e.getMessage, "column names must be specified")
        errorCaught = true
    }
    assertEquals(errorCaught, true)
  }


  private val columnSets: List[(String, List[String])] =
    List("2 columns" -> List("name", "data"), "5 columns" -> List("z", "y", "x", "w", "v"), "20 columns" -> (19 to 0 by -1).map(i => s"c$i").toList)

  private def storedKeys(table: String): List[List[String]] =
    TestDatabase.provider.dao(table).find().resultList().map(_.toBsonDocument.keySet.asScala.toList.filterNot(_ == "_id")).toList

  private def insertColumns(table: String, columns: List[String], rows: Int): Unit = {
    val dao = TestDatabase.provider.dao(table)
    dao.drop().resultList()
    val values = (1 to rows).map(r => columns.indices.map(i => s"${r * 100 + i}").mkString("(", ", ", ")")).mkString(", ")
    MongoSqlQueryHolder(s"INSERT INTO $table (${columns.mkString(", ")}) VALUES $values").run(TestDatabase.provider).resultList()
  }

  columnSets.foreach {
    case (label, columns) =>
      test(s"insert keeps the column order, $label, single row") {
        insertColumns("insert_column_order", columns, 1)
        assertEquals(storedKeys("insert_column_order"), List(columns))
      }

      test(s"insert keeps the column order, $label, multiple rows") {
        insertColumns("insert_column_order", columns, 3)
        assertEquals(storedKeys("insert_column_order"), List(columns, columns, columns))
      }
  }

  test("insert with a column listed twice stores the first value, the second value is ignored") {
    val dao = TestDatabase.provider.dao("insert_column_twice")
    dao.drop().resultList()
    MongoSqlQueryHolder("INSERT INTO insert_column_twice (a, a) VALUES (1, 2)").run(TestDatabase.provider).resultList()
    val documents = dao.find().resultList()
    assertEquals(documents.size, 1)
    assertEquals(storedKeys("insert_column_twice"), List(List("a")))
    assertEquals(documents.head.getLong("a").toLong, 1L)
  }

  test("insert keeps _id first and the other columns in column order") {
    val dao = TestDatabase.provider.dao("insert_column_id")
    dao.drop().resultList()
    MongoSqlQueryHolder("INSERT INTO insert_column_id (name, _id, data) VALUES ('n', 'id1', 1)").run(TestDatabase.provider).resultList()
    val keys = dao.find().resultList().map(_.toBsonDocument.keySet.asScala.toList)
    assertEquals(keys.toList, List(List("_id", "name", "data")))
  }
}
