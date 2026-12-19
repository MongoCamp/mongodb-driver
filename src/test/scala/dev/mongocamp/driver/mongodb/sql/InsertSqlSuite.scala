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

  // the statement is rejected when it is converted, so no document can be inserted
  private def assertRejected(sql: String, message: String): Unit = {
    val error = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
    assert(error.getMessage.contains(message), error.getMessage)
  }

  private def storedValue(table: String, sql: String): Any = {
    val dao = TestDatabase.provider.dao(table)
    dao.drop().resultList()
    MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList()
    val documents = dao.find().resultList()
    assertEquals(documents.size, 1)
    documents.head.toBsonDocument.get("v") match {
      case s: org.bson.BsonString => s.getValue
      case other                  => other
    }
  }

  test("insert with a column listed twice is rejected") {
    assertRejected("INSERT INTO insert_column_twice (a, a) VALUES (1, 2)", "more than once")
    assertRejected("INSERT INTO insert_column_twice (a, b, a) VALUES (1, 2, 3), (4, 5, 6)", "more than once")
  }

  test("insert with columns that differ only in the case are different fields") {
    val dao = TestDatabase.provider.dao("insert_column_case")
    dao.drop().resultList()
    MongoSqlQueryHolder("INSERT INTO insert_column_case (a, A) VALUES (1, 2)").run(TestDatabase.provider).resultList()
    assertEquals(storedKeys("insert_column_case"), List(List("a", "A")))
  }

  test("insert with fewer values than columns is rejected") {
    assertRejected("INSERT INTO insert_count (a, b, c) VALUES (1, 2)", "INSERT has 3 columns but 2 values in row 1")
    assertRejected("INSERT INTO insert_count (a, b, c) VALUES (1)", "INSERT has 3 columns but 1 values in row 1")
  }

  test("insert with more values than columns is rejected") {
    assertRejected("INSERT INTO insert_count (a, b) VALUES (1, 2, 3)", "INSERT has 2 columns but 3 values in row 1")
    assertRejected("INSERT INTO insert_count (a) VALUES (1, 2)", "INSERT has 1 columns but 2 values in row 1")
  }

  test("insert with one row of a multi row insert with the wrong value count is rejected and inserts nothing") {
    val dao = TestDatabase.provider.dao("insert_count")
    dao.drop().resultList()
    assertRejected("INSERT INTO insert_count (a, b) VALUES (1, 2), (3), (5, 6)", "INSERT has 2 columns but 1 values in row 2")
    assertRejected("INSERT INTO insert_count (a, b) VALUES (1, 2), (3, 4), (5, 6, 7)", "INSERT has 2 columns but 3 values in row 3")
    assertEquals(dao.count().result(), 0L)
  }

  test("INSERT ... SELECT is rejected") {
    assertRejected("INSERT INTO insert_select (a) SELECT a FROM people", "INSERT ... SELECT is not supported")
    assertRejected("INSERT INTO insert_select SELECT * FROM people", "INSERT ... SELECT is not supported")
  }

  test("CONCAT and || of literals store the concatenated text") {
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES ('a' || 'b')"), "ab")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES ('a' || 'b' || 'c')"), "abc")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES (CONCAT('a', 1))"), "a1")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES (CONCAT('a', 'b', 'c'))"), "abc")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES ('a' || 1)"), "a1")
  }

  test("CONCAT with a NULL argument stores NULL") {
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES ('a' || NULL)"), new org.bson.BsonNull())
  }

  test("CONCAT keeps the text of a number literal") {
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES (CONCAT('v', 1.0))"), "v1.0")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES (CONCAT('v', 1.50))"), "v1.50")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES (CONCAT('v', -1))"), "v-1")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES (CONCAT('v', 1e3))"), "v1e3")
    assertEquals(storedValue("insert_concat", "INSERT INTO insert_concat (v) VALUES (CONCAT('v', true))"), "vtrue")
  }

  test("CONCAT without argument, with a sign before a column or with a date is rejected") {
    assertRejected("INSERT INTO insert_concat (v) VALUES (CONCAT())", "at least one argument")
    assertRejected("INSERT INTO insert_concat (v) VALUES ('a' || -name)", "only supported for number literals")
    assertRejected("INSERT INTO insert_concat (v) VALUES (CONCAT('a', TIMESTAMP '2020-01-01 00:00:00'))", "date and time")
  }

  test("a multi row insert reports the real cause of a not supported value") {
    val error = intercept[IllegalArgumentException](MongoSqlQueryHolder("INSERT INTO insert_rows (a) VALUES (1), (name_with_sign + 1)"))
    assert(!error.getMessage.contains("not supported expression list"), error.getMessage)
  }

  test("insert with one value per row creates one document per row") {
    val dao = TestDatabase.provider.dao("insert_rows")
    dao.drop().resultList()
    MongoSqlQueryHolder("INSERT INTO insert_rows (a) VALUES (1), (2)").run(TestDatabase.provider).resultList()
    assertEquals(dao.count().result(), 2L)
  }

  test("insert with parenthesed values is one row") {
    val dao = TestDatabase.provider.dao("insert_rows")
    dao.drop().resultList()
    MongoSqlQueryHolder("INSERT INTO insert_rows (a, b) VALUES ((1), (2))").run(TestDatabase.provider).resultList()
    assertEquals(dao.count().result(), 1L)
    assertEquals(storedKeys("insert_rows"), List(List("a", "b")))
  }

  test("CONCAT and || of a column, a placeholder or a non literal are rejected") {
    assertRejected("INSERT INTO insert_concat (v) VALUES ('a' || name)", "only supported for literals")
    assertRejected("INSERT INTO insert_concat (v) VALUES (CONCAT('a', name))", "only supported for literals")
    assertRejected("INSERT INTO insert_concat (v) VALUES (CONCAT('a', :mongocamp_p1))", "only supported for literals")
    assertRejected("INSERT INTO insert_concat (v) VALUES ('a' || ?)", "unbound parameter")
  }

  test("insert keeps _id first and the other columns in column order") {
    val dao = TestDatabase.provider.dao("insert_column_id")
    dao.drop().resultList()
    MongoSqlQueryHolder("INSERT INTO insert_column_id (name, _id, data) VALUES ('n', 'id1', 1)").run(TestDatabase.provider).resultList()
    val keys = dao.find().resultList().map(_.toBsonDocument.keySet.asScala.toList)
    assertEquals(keys.toList, List(List("_id", "name", "data")))
  }
}
