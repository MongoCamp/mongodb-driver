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
    List(
      "2 columns"  -> List("name", "data"),
      "5 columns"  -> List("z", "y", "x", "w", "v"),
      "20 columns" -> (19 to 0 by -1)
        .map(
          i => s"c$i"
        )
        .toList
    )

  private def storedKeys(table: String): List[List[String]] =
    TestDatabase.provider.dao(table).find().resultList().map(_.toBsonDocument.keySet.asScala.toList.filterNot(_ == "_id")).toList

  private def insertColumns(table: String, columns: List[String], rows: Int): Unit = {
    val dao = TestDatabase.provider.dao(table)
    dao.drop().resultList()
    val values = (1 to rows)
      .map(
        r =>
          columns.indices
            .map(
              i => s"${r * 100 + i}"
            )
            .mkString("(", ", ", ")")
      )
      .mkString(", ")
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

  private def insertAndRead(table: String, sql: String): List[org.mongodb.scala.bson.BsonDocument] = {
    val dao = TestDatabase.provider.dao(table)
    dao.drop().resultList()
    MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList()
    dao.find().resultList().map(_.toBsonDocument).toList
  }

  test("insert resolves a dotted column to a nested field") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (address.city, name) VALUES ('x', 'n')")
    assertEquals(docs.size, 1)
    assertEquals(docs.head.keySet.asScala.toList, List("_id", "address", "name"))
    assertEquals(docs.head.getDocument("address").getString("city").getValue, "x")
    assertEquals(docs.head.getString("name").getValue, "n")
    assert(!docs.head.containsKey("city"))
  }

  test("insert merges columns with a shared prefix and nests deeper paths") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (address.city, address.zip, a.b.c) VALUES ('x', '1', 'v')")
    assertEquals(docs.head.getDocument("address").keySet.asScala.toList, List("city", "zip"))
    assertEquals(docs.head.getDocument("a").getDocument("b").getString("c").getValue, "v")
  }

  test("insert drops the table qualifier and the alias of a column") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (insert_nested.a, b) VALUES (1, 2)")
    assertEquals(docs.head.keySet.asScala.toList, List("_id", "a", "b"))
    val aliased = insertAndRead("insert_nested", "INSERT INTO insert_nested AS x (x.a, b) VALUES (1, 2)")
    assertEquals(aliased.head.keySet.asScala.toList, List("_id", "a", "b"))
    val aliasedWithoutAs = insertAndRead("insert_nested", "INSERT INTO insert_nested x (x.a, b) VALUES (1, 2)")
    assertEquals(aliasedWithoutAs.head.keySet.asScala.toList, List("_id", "a", "b"))
  }

  test("insert removes the quotes of the parts of a column") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (\"address\".\"city\") VALUES ('x')")
    assertEquals(docs.head.getDocument("address").getString("city").getValue, "x")
  }

  test("insert on a table named like the first part needs the part twice") {
    val docs = insertAndRead("address", "INSERT INTO address (address.address.city) VALUES ('x')")
    assertEquals(docs.head.getDocument("address").getString("city").getValue, "x")
  }

  test("insert with multiple rows and nested columns") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (address.city, name) VALUES ('x', 'n1'), ('y', 'n2')")
    assertEquals(docs.size, 2)
    assertEquals(docs.map(_.getDocument("address").getString("city").getValue).sorted, List("x", "y"))
    docs.foreach(
      d => assertEquals(d.keySet.asScala.toList, List("_id", "address", "name"))
    )
  }

  test("insert keeps the column order with nested columns") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (z, a.y, a.b, m) VALUES (1, 2, 3, 4)")
    assertEquals(docs.head.keySet.asScala.toList, List("_id", "z", "a", "m"))
    assertEquals(docs.head.getDocument("a").keySet.asScala.toList, List("y", "b"))
  }

  test("insert stores a quoted index as a field") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (items.\"0\".name) VALUES ('n')")
    assertEquals(docs.head.getDocument("items").getDocument("0").getString("name").getValue, "n")
  }

  test("insert rejects duplicate columns after resolving the path") {
    assertRejected("INSERT INTO insert_nested (a, insert_nested.a) VALUES (1, 2)", "more than once")
    assertRejected("INSERT INTO insert_nested (\"a\", a) VALUES (1, 2)", "more than once")
  }

  test("insert rejects overlapping columns in both orders") {
    assertRejected("INSERT INTO insert_nested (address, address.city) VALUES (1, 2)", "overlapping")
    assertRejected("INSERT INTO insert_nested (address.city, address) VALUES (1, 2)", "overlapping")
  }

  test("insert rejects a part that is empty or starts with a dollar") {
    assertRejected("INSERT INTO insert_nested (a.$b) VALUES (1)", "not a valid field path")
    assertRejected("INSERT INTO insert_nested (a.\"\") VALUES (1)", "not a valid field path")
  }

  test("insert with NULL at a nested path stores NULL") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (a.b) VALUES (NULL)")
    assertEquals(docs.head.getDocument("a").get("b"), new org.bson.BsonNull())
  }

  test("insert with CONCAT at a nested path stores the text") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (a.b) VALUES ('x' || 'y')")
    assertEquals(docs.head.getDocument("a").getString("b").getValue, "xy")
  }

  test("insert accepts columns that only share a text prefix") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (address, addressLine) VALUES (1, 2)")
    assertEquals(docs.head.keySet.asScala.toList, List("_id", "address", "addressLine"))
    val nested = insertAndRead("insert_nested", "INSERT INTO insert_nested (a.b, a.bc) VALUES (1, 2)")
    assertEquals(nested.head.getDocument("a").keySet.asScala.toList, List("b", "bc"))
  }

  test("insert rejects the table name after an alias") {
    assertRejected("INSERT INTO insert_nested x (insert_nested.a) VALUES (1)", "unknown table or alias")
  }

  test("insert drops the qualified name of the table from a column") {
    // the schema makes the collection db:insert_nested, the column db.insert_nested.a is the column a (ignoring the case)
    val dao = TestDatabase.provider.dao("db:insert_nested")
    dao.drop().resultList()
    try {
      MongoSqlQueryHolder("INSERT INTO db.insert_nested (db.insert_nested.a, DB.Insert_Nested.b) VALUES (1, 2)").run(TestDatabase.provider).resultList()
      val docs = dao.find().resultList().map(_.toBsonDocument).toList
      assertEquals(docs.size, 1)
      assertEquals(docs.head.keySet.asScala.toList, List("_id", "a", "b"))
      assertEquals(docs.head.getInt64("a").getValue, 1L)
    }
    finally dao.drop().resultList()
  }

  test("insert stores a double-quoted value with a dot as the whole text") {
    assertEquals(storedValue("insert_quoted_dot", "INSERT INTO insert_quoted_dot (v) VALUES (\"x.y\")"), "x.y")
    TestDatabase.provider.dao("insert_quoted_dot").drop().resultList()
  }

  test("insert stores a quoted column without dots as the unquoted field") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (\"label\") VALUES (1)")
    assertEquals(docs.head.keySet.asScala.toList, List("_id", "label"))
  }

  test("insert unescapes a doubled quote in a quoted column") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (\"x\"\"y\", \"a\"\"b\".c) VALUES (1, 2)")
    assertEquals(docs.head.keySet.asScala.toList, List("_id", "x\"y", "a\"b"))
    assertEquals(docs.head.getInt64("x\"y").getValue, 1L)
    assertEquals(docs.head.getDocument("a\"b").getInt64("c").getValue, 2L)
  }

  test("insert unescapes a doubled backtick in a column") {
    val docs = insertAndRead("insert_nested", "INSERT INTO insert_nested (`x``y`) VALUES (1)")
    assertEquals(docs.head.keySet.asScala.toList, List("_id", "x`y"))
  }

  test("insert rejects an empty quoted column") {
    assertRejected("INSERT INTO insert_nested (\"\") VALUES (1)", "not a valid field path")
  }

  test("insert and select address a table name with a doubled quote alike") {
    val dao = TestDatabase.provider.dao("x\"y")
    dao.drop().resultList()
    try {
      val holder = MongoSqlQueryHolder("INSERT INTO \"x\"\"y\" (a) VALUES (1)")
      assertEquals(holder.getCollection, "x\"y")
      holder.run(TestDatabase.provider).resultList()
      assertEquals(dao.find().resultList().size, 1)
      assertEquals(MongoSqlQueryHolder("SELECT * FROM \"x\"\"y\"").run(TestDatabase.provider).resultList().size, 1)
      assertEquals(MongoSqlQueryHolder("DELETE FROM \"x\"\"y\" WHERE a = 1").run(TestDatabase.provider).resultList().head.getLong("deletedCount").toInt, 1)
    }
    finally dao.drop().resultList()
  }

  test("a schema prefix and a quoted table keep the collection separator") {
    assertEquals(MongoSqlQueryHolder("INSERT INTO db.t (a) VALUES (1)").getCollection, "db:t")
    assertEquals(MongoSqlQueryHolder("INSERT INTO \"t2\" (a) VALUES (1)").getCollection, "t2")
  }

  test("a double-quoted value in VALUES stays text") {
    assertEquals(storedValue("insert_quoted_value", "INSERT INTO insert_quoted_value (v) VALUES (\"abc\")"), "abc")
    assertEquals(storedValue("insert_quoted_value", "INSERT INTO insert_quoted_value (v) VALUES (\"123\")"), "123")
    assertEquals(storedValue("insert_quoted_value", "INSERT INTO insert_quoted_value (v) VALUES (\"true\")"), "true")
    TestDatabase.provider.dao("insert_quoted_value").drop().resultList()
  }

  test("a dot inside a quoted table name separates database and collection") {
    assertEquals(MongoSqlQueryHolder("INSERT INTO \"db.t\" (a) VALUES (1)").getCollection, "db:t")
    assertEquals(MongoSqlQueryHolder("INSERT INTO `db.t` (a) VALUES (1)").getCollection, "db:t")
    assertEquals(MongoSqlQueryHolder("SELECT * FROM \"db.t\"").getCollection, "db:t")
    assertEquals(MongoSqlQueryHolder("SELECT * FROM `db.t`").getCollection, "db:t")
  }

  private def notSupported(sql: String) =
    intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](MongoSqlQueryHolder(sql))

  test("H2 INSERT, UPDATE and DELETE clauses that were ignored are rejected") {
    List(
      "insert into t (a) values (1) on conflict (a) do nothing"    -> "ON CONFLICT",
      "insert into t (a) values (1) on duplicate key update a = 2" -> "ON DUPLICATE KEY UPDATE",
      "insert ignore into t (a) values (1)"                        -> "INSERT IGNORE",
      "insert into t (a) values (1) returning a"                   -> "RETURNING",
      "update t set a = 1 returning a"                             -> "RETURNING",
      "delete from t returning a"                                  -> "RETURNING"
    ).foreach {
      case (sql, fragment) => assert(notSupported(sql).getMessage.contains(fragment), sql)
    }
  }

  test("M3 CURRENT_DATE is the start of the day, CURRENT_TIMESTAMP and NOW() are the current time") {
    val dao = TestDatabase.provider.dao("insert_time_keys")
    dao.drop().resultList()
    val before = System.currentTimeMillis()
    MongoSqlQueryHolder("INSERT INTO insert_time_keys (d, ts, n, lts) VALUES (CURRENT_DATE, CURRENT_TIMESTAMP(), NOW(), LOCALTIMESTAMP)")
      .run(TestDatabase.provider)
      .resultList()
    val document = dao.find().resultList().head
    val today    = java.time.LocalDate.now(java.time.ZoneId.systemDefault()).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant.toEpochMilli
    assertEquals(document("d").asDateTime().getValue, today)
    List("ts", "n", "lts").foreach(
      key => assert(document(key).asDateTime().getValue >= before - 1000, key)
    )
    dao.drop().resultList()
  }

  test("DB2 style CURRENT TIMESTAMP and CURRENT DATE and a precision CURRENT_TIMESTAMP(3) are the current time") {
    val dao = TestDatabase.provider.dao("insert_time_keys")
    dao.drop().resultList()
    val before = System.currentTimeMillis()
    MongoSqlQueryHolder("INSERT INTO insert_time_keys (d, ts, p, l) VALUES (CURRENT DATE, CURRENT TIMESTAMP, CURRENT_TIMESTAMP(3), LOCALTIMESTAMP(3))")
      .run(TestDatabase.provider)
      .resultList()
    val document = dao.find().resultList().head
    val today    = java.time.LocalDate.now(java.time.ZoneId.systemDefault()).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant.toEpochMilli
    assertEquals(document("d").asDateTime().getValue, today)
    List("ts", "p", "l").foreach(
      key => assert(document(key).asDateTime().getValue >= before - 1000, key)
    )
    dao.drop().resultList()
  }

  test("M3 DEFAULT, LOCALTIME and CURRENT_TIME are rejected instead of stored as text") {
    List("default", "localtime", "current_time").foreach {
      value =>
        assert(scala.util.Try(MongoSqlQueryHolder(s"INSERT INTO insert_time_keys (a) VALUES ($value)")).isFailure, value)
    }
  }
}
