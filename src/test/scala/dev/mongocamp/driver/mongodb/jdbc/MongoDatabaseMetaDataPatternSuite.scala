package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.ResultSet
import org.mongodb.scala.Document

class MongoDatabaseMetaDataPatternSuite extends BaseJdbcSuite {

  private val schema     = "mongocamp-unit-test"
  private val collection = List("metapat_a1", "metapatXa1", "metapat.dot", "metapat(paren", "metapat%pct")

  override def beforeAll(): Unit = {
    super.beforeAll()
    collection.foreach {
      name =>
        val dao = TestDatabase.provider.dao(name)
        dao.drop().result()
        dao.insertOne(Document("fieldA" -> 1, "field_B" -> 2, "fieldXB" -> 3)).result()
    }
  }

  override def afterAll(): Unit = {
    collection.foreach(
      name => TestDatabase.provider.dao(name).drop().result()
    )
    super.afterAll()
  }

  private def values(rs: ResultSet, column: String): List[String] = {
    val builder = List.newBuilder[String]
    while (rs.next()) builder += rs.getString(column)
    builder.result()
  }

  private def metaData = connection.getMetaData

  private def tables(tablePattern: String): List[String] = values(metaData.getTables(null, schema, tablePattern, null), "TABLE_NAME").sorted

  test("a collection name with more than 10 underscores is found by its own name as pattern") {
    val name = "tmp_a_b_c_d_e_f_g_h_i_j_k_l"
    val dao  = TestDatabase.provider.dao(name)
    dao.drop().result()
    dao.insertOne(Document("fieldA" -> 1)).result()
    try {
      assertEquals(tables(name), List(name))
      assertEquals(values(metaData.getColumns(null, schema, name, "fieldA"), "COLUMN_NAME"), List("fieldA"))
    }
    finally dao.drop().result()
  }

  test("a pattern without wildcard does not return a longer name") {
    val dao = TestDatabase.provider.dao("metaend_abcd")
    val own = TestDatabase.provider.dao("metaend_abc")
    own.drop().result()
    dao.drop().result()
    own.insertOne(Document("a" -> 1)).result()
    dao.insertOne(Document("a" -> 1)).result()
    try assertEquals(tables("metaend_abc"), List("metaend_abc"))
    finally {
      own.drop().result()
      dao.drop().result()
    }
  }

  test("getSearchStringEscape is the backslash") {
    assertEquals(metaData.getSearchStringEscape, "\\")
  }

  test("null patterns match everything") {
    assert(values(metaData.getTables(null, null, null, null), "TABLE_NAME").contains("people"))
    assert(values(metaData.getSchemas(null, null), "TABLE_SCHEM").contains(schema))
    assert(values(metaData.getColumns(null, null, "people", null), "COLUMN_NAME").contains("name"))
    assert(values(metaData.getColumns(null, schema, null, null), "TABLE_NAME").contains("people"))
    assert(values(metaData.getIndexInfo(null, null, "people", false, false), "TABLE_NAME").contains("people"))
    assert(values(metaData.getIndexInfo(null, schema, null, false, false), "TABLE_NAME").contains("people"))
    assert(values(metaData.getPrimaryKeys(null, null, null), "TABLE_NAME").nonEmpty)
    assert(values(metaData.getPrimaryKeys(null, schema, null), "TABLE_NAME").nonEmpty)
    assert(values(metaData.getPrimaryKeys(null, null, "people"), "TABLE_NAME").nonEmpty)
  }

  test("getSchemas without arguments lists the schemas") {
    assert(values(metaData.getSchemas, "TABLE_SCHEM").contains(schema))
  }

  test("percent matches any sequence and underscore any single character") {
    assertEquals(tables("metapat%"), collection.sorted)
    assertEquals(tables("metapat_a1"), List("metapatXa1", "metapat_a1"))
    assertEquals(tables("metapat%a1"), List("metapatXa1", "metapat_a1"))
  }

  test("a pattern without wildcards is an exact match") {
    assertEquals(tables("metapat_a1".replace("_", "\\_")), List("metapat_a1"))
    assertEquals(tables("metapatXa1"), List("metapatXa1"))
    assertEquals(tables("metapat"), Nil)
    assertEquals(tables("etapatXa1"), Nil)
  }

  test("the escape character makes percent and underscore literal") {
    assertEquals(tables("metapat\\%pct"), List("metapat%pct"))
    assertEquals(tables("metapat\\_a1"), List("metapat_a1"))
  }

  test("regex metacharacters are literal") {
    assertEquals(tables("metapat.dot"), List("metapat.dot"))
    assertEquals(tables("metapat.%"), List("metapat.dot"))
    assertEquals(tables("metapat(paren"), List("metapat(paren"))
    assertEquals(tables("metapat(%"), List("metapat(paren"))
    assertEquals(tables("(.*)"), Nil)
    assertEquals(values(metaData.getSchemas(null, "mongocamp-unit-test$"), "TABLE_SCHEM"), Nil)
    assertEquals(values(metaData.getSchemas(null, "mongocamp-unit-test"), "TABLE_SCHEM"), List(schema))
  }

  test("an escape character before any other character is a literal backslash") {
    assertEquals(tables("metapat\\x"), Nil)
    assertEquals(tables("metapat\\"), Nil)
    assertEquals(tables("metapat\\x%"), Nil)
    assertEquals(tables("metapat\\%pct"), List("metapat%pct"))
  }

  test("getColumns applies the patterns to schema, table and column name") {
    def columns(columnPattern: String): List[String] = values(metaData.getColumns(null, schema, "metapatXa1", columnPattern), "COLUMN_NAME")
    assertEquals(columns("fieldA"), List("fieldA"))
    assertEquals(columns("field\\_B"), List("field_B"))
    assertEquals(columns("field_B").sorted, List("fieldXB", "field_B"))
    assertEquals(columns("field%B").sorted, List("fieldXB", "field_B"))
    assertEquals(columns("fieldA%"), List("fieldA"))
    assertEquals(values(metaData.getColumns(null, "mongocamp-unit-%", "metapat.dot", "fieldA"), "TABLE_NAME"), List("metapat.dot"))
  }

  test("getIndexInfo and getPrimaryKeys take names, a null name matches all, a regex is not applied") {
    assert(values(metaData.getIndexInfo(null, schema, "metapat.dot", false, false), "TABLE_NAME").forall(_ == "metapat.dot"))
    assert(values(metaData.getIndexInfo(null, schema, "metapat.dot", false, false), "TABLE_NAME").nonEmpty)
    assertEquals(values(metaData.getIndexInfo(null, schema, "metapat.d.t", false, false), "TABLE_NAME"), Nil)
    assertEquals(values(metaData.getIndexInfo(null, schema, "metapat(%", false, false), "TABLE_NAME"), Nil)
    assert(values(metaData.getPrimaryKeys(null, schema, "metapat(paren"), "TABLE_NAME").forall(_ == "metapat(paren"))
  }
}
