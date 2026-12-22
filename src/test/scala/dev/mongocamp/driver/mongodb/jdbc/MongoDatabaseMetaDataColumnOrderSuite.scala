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
      List(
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
    )
  }

  test("getColumns lists its columns in JDBC order, the legacy SCOPE_CATLOG comes last") {
    assertEquals(
      labelsByPosition(connection.getMetaData.getColumns(null, schema, "people", "")),
      List(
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
        "IS_GENERATEDCOLUMN",
        "SCOPE_CATLOG"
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
        "TYPE_NAME",
        "DATA_TYPE",
        "PRECISION",
        "LITERAL_PREFIX",
        "LITERAL_SUFFIX",
        "CREATE_PARAMS",
        "NULLABLE",
        "CASE_SENSITIVE",
        "SEARCHABLE",
        "UNSIGNED_ATTRIBUTE",
        "FIXED_PREC_SCALE",
        "AUTO_INCREMENT",
        "LOCAL_TYPE_NAME",
        "MINIMUM_SCALE",
        "MAXIMUM_SCALE",
        "SQL_DATA_TYPE",
        "SQL_DATETIME_SUB",
        "NUM_PREC_RADIX"
      )
    )
  }

  test("getIndexInfo lists its columns in JDBC order") {
    assertEquals(
      labelsByPosition(connection.getMetaData.getIndexInfo(null, schema, "people", false, false)),
      List(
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
    byIndex.foreach {
      case (name, positions) => assertEquals(positions, (1 to positions.size).toList, name)
    }
  }

  // JDBC types of the javadoc: S String, I int, H short (stored as int, getShort reads it), L long, B boolean; null is allowed everywhere
  private val S = "S"; private val I = "I"; private val H = "H"; private val L = "L"; private val B = "B"

  private def assertTypes(resultSet: ResultSet, expected: List[(String, String)], name: String): Unit = {
    assertEquals(labelsByPosition(resultSet).filterNot(_ == "SCOPE_CATLOG"), expected.map(_._1), name)
    var rows = 0
    while (resultSet.next()) {
      rows += 1
      expected.foreach {
        case (column, kind) =>
          val value = resultSet.getObject(column)
          val ok    = value == null || (kind match {
            case "S" => value.isInstanceOf[String]
            case "I" => value.isInstanceOf[java.lang.Integer]
            case "H" => value.isInstanceOf[java.lang.Integer] && resultSet.getInt(column) == resultSet.getShort(column)
            case "L" => value.isInstanceOf[java.lang.Long]
            case "B" => value.isInstanceOf[java.lang.Boolean]
          })
          assert(ok, s"$name.$column should be $kind but is ${if (value == null) "null" else value.getClass.getName}")
      }
    }
    assert(rows > 0, name)
  }

  test("every DatabaseMetaData result set returns the JDBC javadoc type per column") {
    val md = connection.getMetaData
    assertTypes(
      md.getTables(null, schema, "people", null),
      List(
        "TABLE_CAT"                 -> S,
        "TABLE_SCHEM"               -> S,
        "TABLE_NAME"                -> S,
        "TABLE_TYPE"                -> S,
        "REMARKS"                   -> S,
        "TYPE_CAT"                  -> S,
        "TYPE_SCHEM"                -> S,
        "TYPE_NAME"                 -> S,
        "SELF_REFERENCING_COL_NAME" -> S,
        "REF_GENERATION"            -> S
      ),
      "getTables"
    )
    assertTypes(md.getSchemas, List("TABLE_SCHEM" -> S, "TABLE_CATALOG" -> S), "getSchemas")
    assertTypes(md.getCatalogs, List("TABLE_CAT" -> S), "getCatalogs")
    assertTypes(md.getTableTypes, List("TABLE_TYPE" -> S), "getTableTypes")
    assertTypes(
      md.getColumns(null, schema, "people", ""),
      List(
        "TABLE_CAT"          -> S,
        "TABLE_SCHEM"        -> S,
        "TABLE_NAME"         -> S,
        "COLUMN_NAME"        -> S,
        "DATA_TYPE"          -> I,
        "TYPE_NAME"          -> S,
        "COLUMN_SIZE"        -> I,
        "BUFFER_LENGTH"      -> I,
        "DECIMAL_DIGITS"     -> I,
        "NUM_PREC_RADIX"     -> I,
        "NULLABLE"           -> I,
        "REMARKS"            -> S,
        "COLUMN_DEF"         -> S,
        "SQL_DATA_TYPE"      -> I,
        "SQL_DATETIME_SUB"   -> I,
        "CHAR_OCTET_LENGTH"  -> I,
        "ORDINAL_POSITION"   -> I,
        "IS_NULLABLE"        -> S,
        "SCOPE_CATALOG"      -> S,
        "SCOPE_SCHEMA"       -> S,
        "SCOPE_TABLE"        -> S,
        "SOURCE_DATA_TYPE"   -> H,
        "IS_AUTOINCREMENT"   -> S,
        "IS_GENERATEDCOLUMN" -> S
      ),
      "getColumns"
    )
    assertTypes(
      md.getPrimaryKeys(null, schema, "people"),
      List("TABLE_CAT" -> S, "TABLE_SCHEM" -> S, "TABLE_NAME" -> S, "COLUMN_NAME" -> S, "KEY_SEQ" -> H, "PK_NAME" -> S),
      "getPrimaryKeys"
    )
    assertTypes(
      md.getTypeInfo,
      List(
        "TYPE_NAME"          -> S,
        "DATA_TYPE"          -> I,
        "PRECISION"          -> I,
        "LITERAL_PREFIX"     -> S,
        "LITERAL_SUFFIX"     -> S,
        "CREATE_PARAMS"      -> S,
        "NULLABLE"           -> H,
        "CASE_SENSITIVE"     -> B,
        "SEARCHABLE"         -> H,
        "UNSIGNED_ATTRIBUTE" -> B,
        "FIXED_PREC_SCALE"   -> B,
        "AUTO_INCREMENT"     -> B,
        "LOCAL_TYPE_NAME"    -> S,
        "MINIMUM_SCALE"      -> H,
        "MAXIMUM_SCALE"      -> H,
        "SQL_DATA_TYPE"      -> I,
        "SQL_DATETIME_SUB"   -> I,
        "NUM_PREC_RADIX"     -> I
      ),
      "getTypeInfo"
    )
    assertTypes(
      md.getIndexInfo(null, schema, "people", false, false),
      List(
        "TABLE_CAT"        -> S,
        "TABLE_SCHEM"      -> S,
        "TABLE_NAME"       -> S,
        "NON_UNIQUE"       -> B,
        "INDEX_QUALIFIER"  -> S,
        "INDEX_NAME"       -> S,
        "TYPE"             -> H,
        "ORDINAL_POSITION" -> H,
        "COLUMN_NAME"      -> S,
        "ASC_OR_DESC"      -> S,
        "CARDINALITY"      -> L,
        "PAGES"            -> L,
        "FILTER_CONDITION" -> S
      ),
      "getIndexInfo"
    )
  }

  test("getPrimaryKeys numbers KEY_SEQ from 1") {
    val resultSet = connection.getMetaData.getPrimaryKeys(null, schema, "people")
    var rows      = 0
    while (resultSet.next()) {
      rows += 1
      assertEquals(resultSet.getInt("KEY_SEQ"), 1)
    }
    assert(rows > 0)
  }

  test("getIndexInfo reports TYPE as tableIndexOther") {
    val resultSet = connection.getMetaData.getIndexInfo(null, schema, "people", false, false)
    var rows      = 0
    while (resultSet.next()) {
      rows += 1
      assertEquals(resultSet.getInt("TYPE"), java.sql.DatabaseMetaData.tableIndexOther.toInt)
    }
    assert(rows > 0)
  }
}
