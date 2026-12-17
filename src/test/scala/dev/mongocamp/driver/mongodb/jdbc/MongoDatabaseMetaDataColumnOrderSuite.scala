package dev.mongocamp.driver.mongodb.jdbc

import java.sql.ResultSet

class MongoDatabaseMetaDataColumnOrderSuite extends BaseJdbcSuite {

  private val schema = "mongocamp-unit-test"

  private def labelsByPosition(resultSet: ResultSet): List[String] = {
    val md = resultSet.getMetaData
    (1 to md.getColumnCount).map(md.getColumnLabel).toList
  }

  test("getTables lists its columns in JDBC order") {
    assertEquals(
      labelsByPosition(connection.getMetaData.getTables(null, schema, "people", null)),
      List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS", "TYPE_CAT", "TYPE_SCHEM", "TYPE_NAME", "SELF_REFERENCING_COL_NAME", "REF_GENERATION")
    )
  }

  test("getColumns lists its columns in JDBC order, the legacy SCOPE_CATLOG comes last") {
    assertEquals(
      labelsByPosition(connection.getMetaData.getColumns(null, schema, "people", "")),
      List(
        "TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME", "COLUMN_SIZE", "BUFFER_LENGTH", "DECIMAL_DIGITS", "NUM_PREC_RADIX", "NULLABLE",
        "REMARKS", "COLUMN_DEF", "SQL_DATA_TYPE", "SQL_DATETIME_SUB", "CHAR_OCTET_LENGTH", "ORDINAL_POSITION", "IS_NULLABLE", "SCOPE_CATALOG", "SCOPE_SCHEMA", "SCOPE_TABLE",
        "SOURCE_DATA_TYPE", "IS_AUTOINCREMENT", "IS_GENERATEDCOLUMN", "SCOPE_CATLOG"
      )
    )
  }

  test("getPrimaryKeys lists its columns in JDBC order") {
    val resultSet = connection.getMetaData.getPrimaryKeys(null, schema, "people")
    assertEquals(labelsByPosition(resultSet), List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME"))
  }

  test("getTypeInfo lists its columns in JDBC order") {
    assertEquals(
      labelsByPosition(connection.getMetaData.getTypeInfo),
      List(
        "TYPE_NAME", "DATA_TYPE", "PRECISION", "LITERAL_PREFIX", "LITERAL_SUFFIX", "CREATE_PARAMS", "NULLABLE", "CASE_SENSITIVE", "SEARCHABLE", "UNSIGNED_ATTRIBUTE",
        "FIXED_PREC_SCALE", "AUTO_INCREMENT", "LOCAL_TYPE_NAME", "MINIMUM_SCALE", "MAXIMUM_SCALE", "SQL_DATA_TYPE", "SQL_DATETIME_SUB", "NUM_PREC_RADIX"
      )
    )
  }

  test("getIndexInfo lists its columns in JDBC order") {
    assertEquals(
      labelsByPosition(connection.getMetaData.getIndexInfo(null, schema, "people", false, false)),
      List(
        "TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "NON_UNIQUE", "INDEX_QUALIFIER", "INDEX_NAME", "TYPE", "ORDINAL_POSITION", "COLUMN_NAME", "ASC_OR_DESC", "CARDINALITY",
        "PAGES", "FILTER_CONDITION"
      )
    )
  }

  test("getTypeInfo PRECISION is an integer") {
    val resultSet = connection.getMetaData.getTypeInfo
    assertEquals(resultSet.getMetaData.getColumnType(3), java.sql.Types.INTEGER)
    var rows = 0
    while (resultSet.next()) {
      rows += 1
      assert(resultSet.getObject("PRECISION").isInstanceOf[java.lang.Integer], resultSet.getObject("PRECISION").getClass.getName)
    }
    assert(rows > 0)
  }

  test("getColumns numbers ORDINAL_POSITION from 1 per table") {
    val resultSet = connection.getMetaData.getColumns(null, schema, "people", "")
    val positions = scala.collection.mutable.ListBuffer[Int]()
    while (resultSet.next()) positions += resultSet.getInt("ORDINAL_POSITION")
    assert(positions.nonEmpty)
    assertEquals(positions.toList, (1 to positions.size).toList)
  }

  test("getIndexInfo numbers ORDINAL_POSITION from 1 per index") {
    val resultSet = connection.getMetaData.getIndexInfo(null, schema, "people", false, false)
    val byIndex   = scala.collection.mutable.LinkedHashMap[String, List[Int]]()
    while (resultSet.next()) {
      val name = resultSet.getString("INDEX_NAME")
      byIndex.update(name, byIndex.getOrElse(name, Nil) :+ resultSet.getInt("ORDINAL_POSITION"))
    }
    assert(byIndex.nonEmpty)
    byIndex.foreach { case (name, positions) => assertEquals(positions, (1 to positions.size).toList, name) }
  }
}
