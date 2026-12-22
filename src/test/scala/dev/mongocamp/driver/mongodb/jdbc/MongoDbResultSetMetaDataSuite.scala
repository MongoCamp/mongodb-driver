package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSetMetaData
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import java.sql.ResultSetMetaData
import org.mongodb.scala.bson.BsonBoolean
import org.mongodb.scala.bson.BsonDouble
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.bson.BsonNumber
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.BsonValue
import org.mongodb.scala.Document

class MongoDbResultSetMetaDataSuite extends BaseJdbcSuite {

  var metaData: ResultSetMetaData = null

  override def beforeAll(): Unit = {
    super.beforeAll()
    val preparedStatement2 = MongoPreparedStatement(connection.asInstanceOf[MongoJdbcConnection])
    preparedStatement2.executeUpdate("drop table testCollection")
    preparedStatement2.executeUpdate("insert into testCollection (intField, stringField, booleanField) values (1, 'test', true)")
    preparedStatement2.executeUpdate("insert into testCollection (intField, stringField, booleanField) values (2, 'test2', false)")
    metaData = preparedStatement2.executeQuery("select intField, booleanField, stringField from testCollection").getMetaData
  }

  test("getColumnCount should return the correct column count") {
    assertEquals(metaData.getColumnCount, 3)
  }

  test("getColumnLabel should return the correct column label") {
    assertEquals(metaData.getColumnLabel(1), "intField")
    assertEquals(metaData.getColumnLabel(2), "booleanField")
    assertEquals(metaData.getColumnLabel(3), "stringField")
  }

  test("getColumnName should return the correct column name") {
    assertEquals(metaData.getColumnName(1), "intField")
  }

  test("isAutoIncrement should return false") {
    assert(!metaData.isAutoIncrement(1))
  }

  test("isCaseSensitive should return true") {
    assert(metaData.isCaseSensitive(1))
  }

  test("isSearchable should return true") {
    assert(metaData.isSearchable(1))
  }

  test("isCurrency should return false") {
    assert(!metaData.isCurrency(1))
  }

  test("isNullable should return columnNullable") {
    assertEquals(metaData.isNullable(1), java.sql.ResultSetMetaData.columnNullable)
  }

  test("isSigned should return true for a numeric column") {
    assert(metaData.isSigned(1))
  }

  test("getColumnDisplaySize should return Int.MaxValue") {
    assertEquals(metaData.getColumnDisplaySize(1), Int.MaxValue)
  }

  test("getSchemaName should return the database name") {
    assertEquals(metaData.getSchemaName(1), "mongocamp-unit-test")
  }

  test("getPrecision should return 0") {
    assertEquals(metaData.getPrecision(1), 0)
  }

  test("getScale should return 0") {
    assertEquals(metaData.getScale(1), 0)
  }

  test("getTableName should return the collection name") {
    assertEquals(metaData.getTableName(1), "testCollection")
  }

  test("getCatalogName should return the catalog of the DatabaseMetaData") {
    assertEquals(metaData.getCatalogName(1), "mongodb")
    val catalogs = connection.getMetaData.getCatalogs
    assert(catalogs.next())
    assertEquals(metaData.getCatalogName(1), catalogs.getString("TABLE_CAT"))
    catalogs.close()
  }

  test("getColumnType should return the correct SQL type") {
    assertEquals(metaData.getColumnType(1), java.sql.Types.BIGINT)
    assertEquals(metaData.getColumnType(2), java.sql.Types.BOOLEAN)
    assertEquals(metaData.getColumnType(3), java.sql.Types.VARCHAR)
  }

  test("getColumnTypeName should return the correct SQL type name") {
    assertEquals(metaData.getColumnTypeName(1), "BIGINT")
    assertEquals(metaData.getColumnTypeName(2), "BOOLEAN")
    assertEquals(metaData.getColumnTypeName(3), "VARCHAR")
  }

  test("isReadOnly should return false") {
    assert(!metaData.isReadOnly(1))
  }

  test("isWritable should return true") {
    assert(metaData.isWritable(1))
  }

  test("isDefinitelyWritable should return true") {
    assert(metaData.isDefinitelyWritable(1))
  }

  test("getColumnClassName should return the correct class name") {
    assertEquals(metaData.getColumnClassName(1), classOf[java.lang.Long].getName)
    assertEquals(metaData.getColumnClassName(2), classOf[java.lang.Boolean].getName)
    assertEquals(metaData.getColumnClassName(3), classOf[java.lang.String].getName)
  }

  test("unwrap should return the meta data") {
    assert(metaData.unwrap(classOf[java.sql.ResultSetMetaData]) eq metaData)
  }

  test("isWrapperFor should be true for the meta data interface and false for others") {
    assert(metaData.isWrapperFor(classOf[java.sql.ResultSetMetaData]))
    assert(!metaData.isWrapperFor(classOf[String]))
  }

  test("getColumnIndex should return the correct index") {
    val metaData2 = metaData.asInstanceOf[MongoDbResultSetMetaData]
    assertEquals(metaData2.getColumnIndex("intField"), 1)
    assertEquals(metaData2.getColumnIndex("booleanField"), 2)
    assertEquals(metaData2.getColumnIndex("stringField"), 3)
  }

  // builds a Document from pairs in order (the varargs Document.apply does not accept a pair sequence on Scala 3)
  private def bsonDocument(pairs: Seq[(String, BsonValue)]): Document = {
    val bson = new org.bson.BsonDocument()
    pairs.foreach {
      case (key, value) => bson.put(key, value)
    }
    Document(bson)
  }

  private def referenceUnion(data: List[Document]): Document = {
    // the first non-null value of a key, null only for a key without any value
    if (data.isEmpty) throw new java.sql.SQLException("No data in ResultSet")
    val bson = new org.bson.BsonDocument()
    data
      .flatMap(_.keys)
      .distinct
      .foreach(
        key => {
          val values = data.flatMap(_.get(key))
          bson.put(key, values.find(!_.isNull).getOrElse(values.head))
        }
      )
    Document(bson)
  }

  private def referenceType(value: Option[BsonValue]): Int = value.orNull match {
    case _: BsonInt32   => java.sql.Types.INTEGER
    case _: BsonInt64   => java.sql.Types.BIGINT
    case _: BsonNumber  => java.sql.Types.DOUBLE
    case _: BsonString  => java.sql.Types.VARCHAR
    case _: BsonBoolean => java.sql.Types.BOOLEAN
    case _              => java.sql.Types.NULL
  }

  test("metadata of random row lists equals the reference union") {
    val random = new scala.util.Random(42)
    val names  = (1 to 15)
      .map(
        i => "key" + i
      )
      .toList
    def randomValue(): BsonValue = random.nextInt(6) match {
      case 0 => BsonInt32(random.nextInt())
      case 1 => BsonInt64(random.nextLong())
      case 2 => BsonDouble(random.nextDouble())
      case 3 => BsonString("v" + random.nextInt(100))
      case 4 => BsonBoolean(random.nextBoolean())
      case _ => BsonNull()
    }
    (1 to 200).foreach(
      _ => {
        val rows = (1 to (1 + random.nextInt(30)))
          .map(
            _ =>
              bsonDocument(
                random
                  .shuffle(names)
                  .take(1 + random.nextInt(15))
                  .map(
                    n => n -> randomValue()
                  )
              )
          )
          .toList
        val expected = referenceUnion(rows)
        val actual   = new MongoDbResultSetMetaData(null, rows)
        // the same columns and types as the old union; the order is the order of first appearance in the rows
        // (the old code followed `Document.keys`, a Set without order for more than four fields)
        val labels = (1 to actual.getColumnCount).map(actual.getColumnLabel).toList
        assertEquals(labels, rows.flatMap(_.iterator.map(_._1)).distinct)
        assertEquals(labels.toSet, expected.keys.toSet)
        assertEquals(
          labels
            .map(
              l => l -> actual.getColumnType(labels.indexOf(l) + 1)
            )
            .toMap,
          expected.keys
            .map(
              k => k -> referenceType(expected.get(k))
            )
            .toMap
        )
      }
    )
  }

  test("a metadata with 2000 columns resolves labels and indexes") {
    val doc = bsonDocument(
      (1 to 2000).map(
        i => "c" + i -> (BsonInt32(i): BsonValue)
      )
    )
    val md = new MongoDbResultSetMetaData(null, doc)
    assertEquals(md.getColumnCount, 2000)
    assertEquals(md.getColumnIndex("c1"), 1)
    assertEquals(md.getColumnIndex("c2000"), 2000)
    assertEquals(md.getColumnIndex("nope"), 0)
    assertEquals(md.getColumnLabel(1), "c1")
    assertEquals(md.getColumnLabel(2000), "c2000")
  }

  test("a duplicated label in the select list resolves to its first occurrence") {
    val md = new MongoDbResultSetMetaData(null, List(Document("a" -> 1, "b" -> 2)), List("a", "b", "a"))
    assertEquals(md.getColumnIndex("a"), 1)
    assertEquals(md.getColumnIndex("b"), 2)
    assertEquals(md.getColumnLabel(1), "a")
  }

  test("table, schema and catalog name of a result set without a collection are empty") {
    val tables = connection.getMetaData.getTables(null, null, "%", null)
    val md     = tables.getMetaData
    assertEquals(md.getTableName(1), "")
    assertEquals(md.getSchemaName(1), "")
    assertEquals(md.getCatalogName(1), "")
    val noCollection = new MongoDbResultSetMetaData(null, List(Document("a" -> 1)), List("a"))
    assertEquals(noCollection.getTableName(1), "")
    assertEquals(noCollection.getSchemaName(1), "")
    assertEquals(noCollection.getCatalogName(1), "")
  }

}
