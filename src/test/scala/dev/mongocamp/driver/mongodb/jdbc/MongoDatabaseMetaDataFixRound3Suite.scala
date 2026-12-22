package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.ResultSet
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.model.Filters
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.model.Indexes

class MongoDatabaseMetaDataFixRound3Suite extends BaseJdbcSuite {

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
    while (resultSet.next()) buffer += read(resultSet)
    buffer.toList
  }

  private def labels(resultSet: ResultSet): List[String] = {
    val md = resultSet.getMetaData
    (1 to md.getColumnCount).map(md.getColumnLabel).toList
  }

  // ---- 1. getColumns ORDINAL_POSITION per table, independent of the column pattern

  test("getColumns numbers ORDINAL_POSITION from 1 per table over several tables") {
    withCollection("fix3_cols_a", "fix3_cols_b") {
      dao("fix3_cols_a").insertOne(Document("alpha" -> 1, "bravo" -> "x", "charlie" -> true)).result()
      dao("fix3_cols_b").insertOne(Document("delta" -> 1, "echo" -> "x")).result()
      val rows = readRows(connection.getMetaData.getColumns(null, schema, "fix3_cols_%", null))(
        rs => (rs.getString("TABLE_NAME"), rs.getInt("ORDINAL_POSITION"))
      )
      val byTable = rows.groupBy(_._1)
      assertEquals(byTable.keySet, Set("fix3_cols_a", "fix3_cols_b"))
      byTable.foreach {
        case (table, entries) => assertEquals(entries.map(_._2).sorted, (1 to entries.size).toList, s"ordinals of $table")
      }
    }
  }

  test("getColumns ORDINAL_POSITION is the position of the field in the table, not in the filtered list") {
    withCollection("fix3_cols_pos") {
      dao("fix3_cols_pos").insertOne(Document("alpha" -> 1, "bravo" -> "x", "charlie" -> true)).result()
      val all = readRows(connection.getMetaData.getColumns(null, schema, "fix3_cols_pos", null))(
        rs => (rs.getString("COLUMN_NAME"), rs.getInt("ORDINAL_POSITION"))
      )
      val expected = all.find(_._1 == "bravo").get._2
      assert(expected > 1, "the field used for the pattern must not be the first one")
      val filtered = readRows(connection.getMetaData.getColumns(null, schema, "fix3_cols_pos", "bravo"))(
        rs => (rs.getString("COLUMN_NAME"), rs.getInt("ORDINAL_POSITION"))
      )
      assertEquals(filtered, List(("bravo", expected)))
    }
  }

  // ---- 3. getPrimaryKeys: exactly one row per table, the _id

  test("getPrimaryKeys reports exactly the _id, other unique indexes are not primary keys") {
    withCollection("fix3_pk") {
      dao("fix3_pk").insertOne(Document("email" -> "a@b.c", "name" -> "n")).result()
      dao("fix3_pk").createIndex(Indexes.ascending("email"), IndexOptions().name("email_unique").unique(true)).result()
      dao("fix3_pk")
        .createIndex(Indexes.compoundIndex(Indexes.ascending("name"), Indexes.ascending("email")), IndexOptions().name("name_email_unique").unique(true))
        .result()
      val rows = readRows(connection.getMetaData.getPrimaryKeys(null, schema, "fix3_pk"))(
        rs => (rs.getString("TABLE_NAME"), rs.getString("COLUMN_NAME"), rs.getInt("KEY_SEQ"), rs.getString("PK_NAME"))
      )
      assertEquals(rows, List(("fix3_pk", "_id", 1, "_id_")))
    }
  }

  test("getPrimaryKeys reports the _id of a collection with the default index only") {
    withCollection("fix3_pk_default") {
      dao("fix3_pk_default").insertOne(Document("a" -> 1)).result()
      val rows = readRows(connection.getMetaData.getPrimaryKeys(null, schema, "fix3_pk_default"))(
        rs => (rs.getString("COLUMN_NAME"), rs.getInt("KEY_SEQ"), rs.getString("PK_NAME"))
      )
      assertEquals(rows, List(("_id", 1, "_id_")))
    }
  }

  // ---- 4. index field order (guard or fix, see report)

  private val fiveFields = List("zeta", "alpha", "mid", "beta", "omega")

  private def createFiveFieldIndex(): Unit = {
    dao("fix3_five").insertOne(Document("zeta" -> 1)).result()
    dao("fix3_five")
      .createIndex(
        Indexes.compoundIndex(
          fiveFields.map(
            f => Indexes.ascending(f)
          )*
        ),
        IndexOptions().name("five_idx")
      )
      .result()
  }

  test("MongoIndex.fields keeps the key order of a 5-field compound index") {
    withCollection("fix3_five") {
      createFiveFieldIndex()
      assertEquals(dao("fix3_five").indexList().find(_.name == "five_idx").get.fields, fiveFields)
    }
  }

  test("getIndexInfo lists the columns of a 5-field compound index by ORDINAL_POSITION in creation order") {
    withCollection("fix3_five") {
      createFiveFieldIndex()
      val rows = readRows(connection.getMetaData.getIndexInfo(null, schema, "fix3_five", false, false))(
        rs => (rs.getString("INDEX_NAME"), rs.getInt("ORDINAL_POSITION"), rs.getString("COLUMN_NAME"))
      )
      val five = rows.filter(_._1 == "five_idx").sortBy(_._2)
      assertEquals(five.map(_._2), List(1, 2, 3, 4, 5))
      assertEquals(five.map(_._3), fiveFields)
    }
  }

  // ---- 5. getIndexInfo values per javadoc

  private case class IndexRow(
    cat: String,
    qualifier: String,
    name: String,
    nonUnique: Boolean,
    tpe: Int,
    ordinal: Int,
    column: String,
    ascDesc: String,
    filter: String
  )

  private def createMixedIndexes(): Unit = {
    val d = dao("fix3_idx")
    d.insertOne(
      Document("a" -> 1, "b" -> 1, "c" -> 1, "d" -> 1, "h" -> 1, "t" -> "text", "geo" -> Document("type" -> "Point", "coordinates" -> List(1.0, 2.0)), "p" -> 7)
    ).result()
    // created in an order that is not the expected result order
    d.createIndex(Indexes.ascending("b"), IndexOptions().name("b_idx")).result()
    d.createIndex(Indexes.ascending("a"), IndexOptions().name("a_unique").unique(true)).result()
    d.createIndex(Indexes.compoundIndex(Indexes.ascending("c"), Indexes.descending("d")), IndexOptions().name("c_ad")).result()
    d.createIndex(Indexes.hashed("h"), IndexOptions().name("h_hash")).result()
    d.createIndex(Indexes.text("t"), IndexOptions().name("t_text")).result()
    d.createIndex(Indexes.geo2dsphere("geo"), IndexOptions().name("g_geo")).result()
    d.createIndex(Indexes.ascending("p"), IndexOptions().name("p_part").partialFilterExpression(Filters.gt("p", 5))).result()
  }

  private def indexRows(unique: Boolean = false): List[IndexRow] =
    readRows(connection.getMetaData.getIndexInfo(null, schema, "fix3_idx", unique, false))(
      rs =>
        IndexRow(
          rs.getString("TABLE_CAT"),
          rs.getString("INDEX_QUALIFIER"),
          rs.getString("INDEX_NAME"),
          rs.getBoolean("NON_UNIQUE"),
          rs.getInt("TYPE"),
          rs.getInt("ORDINAL_POSITION"),
          rs.getString("COLUMN_NAME"),
          rs.getString("ASC_OR_DESC"),
          rs.getString("FILTER_CONDITION")
        )
    )

  test("getIndexInfo with unique = true returns only unique indexes") {
    withCollection("fix3_idx") {
      createMixedIndexes()
      val rows = indexRows(unique = true)
      assertEquals(rows.map(_.name).toSet, Set("_id_", "a_unique"))
      assert(rows.forall(!_.nonUnique))
    }
  }

  test("getIndexInfo ASC_OR_DESC is A for 1, D for -1 and null for text, hashed and 2dsphere indexes") {
    withCollection("fix3_idx") {
      createMixedIndexes()
      val rows                                           = indexRows()
      def ascDesc(index: String): List[(String, String)] = rows
        .filter(_.name == index)
        .sortBy(_.ordinal)
        .map(
          r => (r.column, r.ascDesc)
        )
      assertEquals(ascDesc("b_idx"), List(("b", "A")))
      assertEquals(ascDesc("c_ad"), List(("c", "A"), ("d", "D")))
      assert(rows.filter(_.name == "h_hash").nonEmpty && rows.filter(_.name == "h_hash").forall(_.ascDesc == null))
      assert(rows.filter(_.name == "t_text").nonEmpty && rows.filter(_.name == "t_text").forall(_.ascDesc == null))
      assert(rows.filter(_.name == "g_geo").nonEmpty && rows.filter(_.name == "g_geo").forall(_.ascDesc == null))
    }
  }

  test("getIndexInfo INDEX_QUALIFIER is the catalog, the same value as TABLE_CAT") {
    withCollection("fix3_idx") {
      createMixedIndexes()
      val rows = indexRows()
      assert(rows.nonEmpty)
      assert(
        rows.forall(
          r => r.qualifier == r.cat
        ),
        rows
          .map(
            r => (r.cat, r.qualifier)
          )
          .distinct
          .toString
      )
    }
  }

  test("getIndexInfo FILTER_CONDITION is null, or the partialFilterExpression as JSON") {
    withCollection("fix3_idx") {
      createMixedIndexes()
      val rows = indexRows()
      assert(rows.filter(_.name != "p_part").forall(_.filter == null), "indexes without a partial filter have no condition")
      val partial = rows.filter(_.name == "p_part")
      assert(partial.nonEmpty)
      partial.foreach {
        r =>
          assert(r.filter != null, "partial index has a condition")
          assert(r.filter.contains("$gt") && r.filter.contains("\"p\""), r.filter)
      }
    }
  }

  test("getIndexInfo TYPE is tableIndexHashed for hashed indexes, else tableIndexOther") {
    withCollection("fix3_idx") {
      createMixedIndexes()
      val rows = indexRows()
      assert(rows.filter(_.name == "h_hash").nonEmpty)
      rows.foreach {
        r =>
          assertEquals(
            r.tpe,
            if (r.name == "h_hash") java.sql.DatabaseMetaData.tableIndexHashed.toInt else java.sql.DatabaseMetaData.tableIndexOther.toInt,
            r.name
          )
      }
    }
  }

  test("getIndexInfo rows are sorted by NON_UNIQUE, TYPE, INDEX_NAME, ORDINAL_POSITION") {
    withCollection("fix3_idx") {
      createMixedIndexes()
      val rows     = indexRows()
      val expected = rows.sortBy(
        r => (r.nonUnique, r.tpe, r.name, r.ordinal)
      )
      assertEquals(
        rows.map(
          r => (r.name, r.ordinal)
        ),
        expected.map(
          r => (r.name, r.ordinal)
        )
      )
      assert(rows.size > 5)
    }
  }

  // ---- 6. getTableTypes / getTables types

  test("getTableTypes returns TABLE and VIEW") {
    assertEquals(readRows(connection.getMetaData.getTableTypes)(_.getString("TABLE_TYPE")), List("TABLE", "VIEW"))
  }

  private def peopleTables(types: Array[String]): List[String] =
    readRows(connection.getMetaData.getTables(null, schema, "people", types))(_.getString("TABLE_NAME"))

  test("getTables with types null returns all tables") {
    assertEquals(peopleTables(null), List("people"))
  }

  test("getTables with an empty types array returns all tables, as 3.3.7 did") {
    assertEquals(peopleTables(Array.empty[String]), List("people"))
  }

  test("getTables with types TABLE or the legacy COLLECTION (case-insensitive) returns the tables") {
    assertEquals(peopleTables(Array("TABLE")), List("people"))
    assertEquals(peopleTables(Array("table")), List("people"))
    assertEquals(peopleTables(Array("COLLECTION")), List("people"))
    assertEquals(peopleTables(Array("collection")), List("people"))
    assertEquals(peopleTables(Array("VIEW", "TABLE")), List("people"))
  }

  test("getTables with types without TABLE or COLLECTION returns no table") {
    assertEquals(peopleTables(Array("VIEW")), Nil)
    assertEquals(peopleTables(Array("SYSTEM TABLE", "VIEW")), Nil)
  }

  // ---- 7. every ResultSet method returns a non-null, empty ResultSet with the javadoc columns

  private val keyColumns = List(
    "PKTABLE_CAT",
    "PKTABLE_SCHEM",
    "PKTABLE_NAME",
    "PKCOLUMN_NAME",
    "FKTABLE_CAT",
    "FKTABLE_SCHEM",
    "FKTABLE_NAME",
    "FKCOLUMN_NAME",
    "KEY_SEQ",
    "UPDATE_RULE",
    "DELETE_RULE",
    "FK_NAME",
    "PK_NAME",
    "DEFERRABILITY"
  )

  private val bestRowColumns = List("SCOPE", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME", "COLUMN_SIZE", "BUFFER_LENGTH", "DECIMAL_DIGITS", "PSEUDO_COLUMN")

  private def emptyResultSets: List[(String, () => ResultSet, List[String])] = {
    def md = connection.getMetaData // read inside the test, the connection opens in beforeAll
    List(
      (
        "getProcedures",
        () => md.getProcedures(null, null, "%"),
        List("PROCEDURE_CAT", "PROCEDURE_SCHEM", "PROCEDURE_NAME", "reserved1", "reserved2", "reserved3", "REMARKS", "PROCEDURE_TYPE", "SPECIFIC_NAME")
      ),
      (
        "getProcedureColumns",
        () => md.getProcedureColumns(null, null, "%", "%"),
        List(
          "PROCEDURE_CAT",
          "PROCEDURE_SCHEM",
          "PROCEDURE_NAME",
          "COLUMN_NAME",
          "COLUMN_TYPE",
          "DATA_TYPE",
          "TYPE_NAME",
          "PRECISION",
          "LENGTH",
          "SCALE",
          "RADIX",
          "NULLABLE",
          "REMARKS",
          "COLUMN_DEF",
          "SQL_DATA_TYPE",
          "SQL_DATETIME_SUB",
          "CHAR_OCTET_LENGTH",
          "ORDINAL_POSITION",
          "IS_NULLABLE",
          "SPECIFIC_NAME"
        )
      ),
      ("getUDTs", () => md.getUDTs(null, null, "%", null), List("TYPE_CAT", "TYPE_SCHEM", "TYPE_NAME", "CLASS_NAME", "DATA_TYPE", "REMARKS", "BASE_TYPE")),
      (
        "getSuperTypes",
        () => md.getSuperTypes(null, null, "%"),
        List("TYPE_CAT", "TYPE_SCHEM", "TYPE_NAME", "SUPERTYPE_CAT", "SUPERTYPE_SCHEM", "SUPERTYPE_NAME")
      ),
      ("getSuperTables", () => md.getSuperTables(null, null, "%"), List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "SUPERTABLE_NAME")),
      (
        "getAttributes",
        () => md.getAttributes(null, null, "%", "%"),
        List(
          "TYPE_CAT",
          "TYPE_SCHEM",
          "TYPE_NAME",
          "ATTR_NAME",
          "DATA_TYPE",
          "ATTR_TYPE_NAME",
          "ATTR_SIZE",
          "DECIMAL_DIGITS",
          "NUM_PREC_RADIX",
          "NULLABLE",
          "REMARKS",
          "ATTR_DEF",
          "SQL_DATA_TYPE",
          "SQL_DATETIME_SUB",
          "CHAR_OCTET_LENGTH",
          "ORDINAL_POSITION",
          "IS_NULLABLE",
          "SCOPE_CATALOG",
          "SCOPE_SCHEMA",
          "SCOPE_TABLE",
          "SOURCE_DATA_TYPE"
        )
      ),
      (
        "getColumnPrivileges",
        () => md.getColumnPrivileges(null, schema, "people", "%"),
        List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "GRANTOR", "GRANTEE", "PRIVILEGE", "IS_GRANTABLE")
      ),
      (
        "getTablePrivileges",
        () => md.getTablePrivileges(null, schema, "people"),
        List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "GRANTOR", "GRANTEE", "PRIVILEGE", "IS_GRANTABLE")
      ),
      ("getBestRowIdentifier", () => md.getBestRowIdentifier(null, schema, "people", java.sql.DatabaseMetaData.bestRowSession, true), bestRowColumns),
      ("getVersionColumns", () => md.getVersionColumns(null, schema, "people"), bestRowColumns),
      ("getImportedKeys", () => md.getImportedKeys(null, schema, "people"), keyColumns),
      ("getExportedKeys", () => md.getExportedKeys(null, schema, "people"), keyColumns),
      ("getCrossReference", () => md.getCrossReference(null, schema, "people", null, schema, "books"), keyColumns),
      (
        "getFunctions",
        () => md.getFunctions(null, null, "%"),
        List("FUNCTION_CAT", "FUNCTION_SCHEM", "FUNCTION_NAME", "REMARKS", "FUNCTION_TYPE", "SPECIFIC_NAME")
      ),
      (
        "getFunctionColumns",
        () => md.getFunctionColumns(null, null, "%", "%"),
        List(
          "FUNCTION_CAT",
          "FUNCTION_SCHEM",
          "FUNCTION_NAME",
          "COLUMN_NAME",
          "COLUMN_TYPE",
          "DATA_TYPE",
          "TYPE_NAME",
          "PRECISION",
          "LENGTH",
          "SCALE",
          "RADIX",
          "NULLABLE",
          "REMARKS",
          "CHAR_OCTET_LENGTH",
          "ORDINAL_POSITION",
          "IS_NULLABLE",
          "SPECIFIC_NAME"
        )
      ),
      (
        "getPseudoColumns",
        () => md.getPseudoColumns(null, schema, "people", "%"),
        List(
          "TABLE_CAT",
          "TABLE_SCHEM",
          "TABLE_NAME",
          "COLUMN_NAME",
          "DATA_TYPE",
          "COLUMN_SIZE",
          "DECIMAL_DIGITS",
          "NUM_PREC_RADIX",
          "COLUMN_USAGE",
          "REMARKS",
          "CHAR_OCTET_LENGTH",
          "IS_NULLABLE"
        )
      ),
      ("getClientInfoProperties", () => md.getClientInfoProperties, List("NAME", "MAX_LEN", "DEFAULT_VALUE", "DESCRIPTION")),
      // searches that match nothing also carry their columns
      (
        "getTables (no match)",
        () => md.getTables(null, schema, "fix3_no_such_table", null),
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
      ),
      ("getSchemas (no match)", () => md.getSchemas(null, "fix3_no_such_schema"), List("TABLE_SCHEM", "TABLE_CATALOG")),
      (
        "getPrimaryKeys (no match)",
        () => md.getPrimaryKeys(null, schema, "fix3_no_such_table"),
        List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME")
      ),
      (
        "getIndexInfo (no match)",
        () => md.getIndexInfo(null, schema, "fix3_no_such_table", false, false),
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
      ),
      (
        "getColumns (no match)",
        () => md.getColumns(null, schema, "fix3_no_such_table", null),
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
    )
  }

  emptyResultSets.foreach {
    case (name, call, expectedLabels) =>
      test(s"$name returns a non-null empty ResultSet with the javadoc columns") {
        val rs = call()
        assert(rs != null, s"$name returned null")
        assertEquals(labels(rs), expectedLabels)
        assert(!rs.next(), s"$name must be empty")
      }
  }
}
