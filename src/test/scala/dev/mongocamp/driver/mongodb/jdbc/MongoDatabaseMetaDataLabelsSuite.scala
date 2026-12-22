package dev.mongocamp.driver.mongodb.jdbc

import java.sql.ResultSet

class MongoDatabaseMetaDataLabelsSuite extends BaseJdbcSuite {

  private val schema = "mongocamp-unit-test"

  private def readAllLabels(name: String, resultSet: ResultSet, labels: List[String]): Int = {
    var rows = 0
    while (resultSet.next()) {
      rows += 1
      labels.foreach(
        label =>
          try resultSet.getString(label)
          catch {
            case e: Exception => fail(s"$name: reading standard column $label failed: ${e.getMessage}")
          }
      )
    }
    rows
  }

  test("getTables rows contain every standard JDBC column") {
    val labels = List(
      "TABLE_CAT",
      "TABLE_SCHEM",
      "TABLE_NAME",
      "TABLE_TYPE",
      "REMARKS",
      "TYPE_CAT",
      "TYPE_SCHEM",
      "TYPE_NAME",
      "SELF_REFERENCING_COL_NAME",
      "REF_GENERATION"
    )
    assert(readAllLabels("getTables", connection.getMetaData.getTables(null, schema, "people", null), labels) >= 1)
  }

  test("getColumns rows contain every standard JDBC column") {
    val labels = List(
      "TABLE_CAT",
      "TABLE_SCHEM",
      "TABLE_NAME",
      "COLUMN_NAME",
      "DATA_TYPE",
      "TYPE_NAME",
      "COLUMN_SIZE",
      "BUFFER_LENGTH",
      "DECIMAL_DIGITS",
      "NUM_PREC_RADIX",
      "NULLABLE",
      "REMARKS",
      "COLUMN_DEF",
      "SQL_DATA_TYPE",
      "SQL_DATETIME_SUB",
      "CHAR_OCTET_LENGTH",
      "ORDINAL_POSITION",
      "IS_NULLABLE",
      "SCOPE_CATALOG",
      "SCOPE_SCHEMA",
      "SCOPE_TABLE",
      "SOURCE_DATA_TYPE",
      "IS_AUTOINCREMENT",
      "IS_GENERATEDCOLUMN"
    )
    val resultSet = connection.getMetaData.getColumns(null, schema, "people", "")
    assert(readAllLabels("getColumns", resultSet, labels) >= 1)
  }

  test("getColumns reports IS_GENERATEDCOLUMN as NO") {
    val resultSet = connection.getMetaData.getColumns(null, schema, "people", "")
    assert(resultSet.next())
    assertEquals(resultSet.getString("IS_GENERATEDCOLUMN"), "NO")
  }

  test("getColumns keeps the misspelled SCOPE_CATLOG as an alias of SCOPE_CATALOG") {
    val resultSet = connection.getMetaData.getColumns(null, schema, "people", "")
    assert(resultSet.next())
    assertEquals(resultSet.getString("SCOPE_CATALOG"), null)
    assertEquals(resultSet.getString("SCOPE_CATLOG"), null)
  }

  test("getIndexInfo rows contain every standard JDBC column") {
    val labels = List(
      "TABLE_CAT",
      "TABLE_SCHEM",
      "TABLE_NAME",
      "NON_UNIQUE",
      "INDEX_QUALIFIER",
      "INDEX_NAME",
      "TYPE",
      "ORDINAL_POSITION",
      "COLUMN_NAME",
      "ASC_OR_DESC",
      "CARDINALITY",
      "PAGES",
      "FILTER_CONDITION"
    )
    assert(readAllLabels("getIndexInfo", connection.getMetaData.getIndexInfo(null, schema, "people", false, false), labels) >= 1)
  }

  test("getPrimaryKeys rows contain every standard JDBC column") {
    val labels = List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME")
    readAllLabels("getPrimaryKeys", connection.getMetaData.getPrimaryKeys(null, schema, "people"), labels)
  }

  test("getSchemas and getCatalogs rows contain every standard JDBC column") {
    assert(readAllLabels("getSchemas", connection.getMetaData.getSchemas, List("TABLE_SCHEM", "TABLE_CATALOG")) >= 1)
    assert(readAllLabels("getCatalogs", connection.getMetaData.getCatalogs, List("TABLE_CAT")) >= 1)
  }

}
