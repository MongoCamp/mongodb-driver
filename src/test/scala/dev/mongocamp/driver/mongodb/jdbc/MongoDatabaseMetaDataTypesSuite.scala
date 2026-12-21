package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSetMetaData
import java.sql.ResultSet
import java.sql.SQLFeatureNotSupportedException
import java.sql.Types
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import org.mongodb.scala.bson.BsonBoolean
import org.mongodb.scala.bson.BsonDateTime
import org.mongodb.scala.bson.BsonDecimal128
import org.mongodb.scala.bson.BsonDouble
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonObjectId
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.BsonValue
import org.mongodb.scala.Document

class MongoDatabaseMetaDataTypesSuite extends BaseJdbcSuite {

  // builds a Document from pairs in order (the varargs Document.apply does not accept a pair sequence on Scala 3)
  private def bsonDocument(pairs: Seq[(String, BsonValue)]): Document = {
    val bson = new org.bson.BsonDocument()
    pairs.foreach { case (key, value) => bson.put(key, value) }
    Document(bson)
  }

  private lazy val typed = new MongoDbResultSetMetaData(
    null,
    bsonDocument(
      List(
        "date"    -> BsonDateTime(1700000000000L),
        "oid"     -> BsonObjectId(new ObjectId()),
        "int"     -> BsonInt32(1),
        "long"    -> BsonInt64(1L),
        "double"  -> BsonDouble(1.5),
        "decimal" -> BsonDecimal128(Decimal128.parse("1.5")),
        "string"  -> BsonString("a"),
        "bool"    -> BsonBoolean(true)
      )
    )
  )

  test("supportsUnion and supportsUnionAll are false") {
    assertEquals(connection.getMetaData.supportsUnion(), false)
    assertEquals(connection.getMetaData.supportsUnionAll(), false)
  }

  test("getColumns reports a date field as TIMESTAMP") {
    val columns = connection.getMetaData.getColumns("%", "mongocamp-unit-test", "people", "registered")
    assert(columns.next())
    assertEquals(columns.getInt("DATA_TYPE"), Types.TIMESTAMP)
  }

  test("RSMD reports a date as TIMESTAMP with the class java.sql.Timestamp") {
    assertEquals(typed.getColumnType(1), Types.TIMESTAMP)
    assertEquals(typed.getColumnTypeName(1), "TIMESTAMP")
    assertEquals(typed.getColumnClassName(1), "java.sql.Timestamp")
  }

  test("RSMD reports an ObjectId as VARCHAR with the class java.lang.String") {
    assertEquals(typed.getColumnType(2), Types.VARCHAR)
    assertEquals(typed.getColumnTypeName(2), "VARCHAR")
    assertEquals(typed.getColumnClassName(2), "java.lang.String")
  }

  test("isSigned is true for int, long, double and decimal columns") {
    List(3, 4, 5, 6).foreach(
      index => assert(typed.isSigned(index), "column " + index)
    )
  }

  test("isSigned is false for string and boolean columns") {
    assert(!typed.isSigned(7))
    assert(!typed.isSigned(8))
  }

  test("a date column of a query is read as Timestamp by getObject and getTimestamp") {
    val resultSet = connection.createStatement().executeQuery("select registered from people limit 1")
    assertEquals(resultSet.getMetaData.getColumnType(1), Types.TIMESTAMP)
    assert(resultSet.next())
    assert(resultSet.getObject(1).isInstanceOf[java.sql.Timestamp])
    assert(resultSet.getTimestamp(1) != null)
  }

  test("the driver is not JDBC compliant") {
    assertEquals(new MongoJdbcDriver().jdbcCompliant(), false)
  }

  test("getParentLogger throws SQLFeatureNotSupportedException") {
    intercept[SQLFeatureNotSupportedException](new MongoJdbcDriver().getParentLogger)
  }

  test("supportsResultSetConcurrency is true for forward-only read-only and updatable") {
    val metaData = connection.getMetaData
    assertEquals(metaData.supportsResultSetConcurrency(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY), true)
    assertEquals(metaData.supportsResultSetConcurrency(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE), true)
  }

  test("supportsResultSetConcurrency stays false for the other result set types") {
    val metaData = connection.getMetaData
    List(ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.TYPE_SCROLL_SENSITIVE).foreach(
      resultSetType => {
        assertEquals(metaData.supportsResultSetConcurrency(resultSetType, ResultSet.CONCUR_READ_ONLY), false)
        assertEquals(metaData.supportsResultSetConcurrency(resultSetType, ResultSet.CONCUR_UPDATABLE), false)
      }
    )
  }

  // updateRow keeps the new values in the current row; deleteRow does not remove the row from the result set and insertRow does not add one
  test("ownUpdatesAreVisible is true, ownDeletesAreVisible and ownInsertsAreVisible are false for forward-only") {
    val metaData = connection.getMetaData
    assertEquals(metaData.ownUpdatesAreVisible(ResultSet.TYPE_FORWARD_ONLY), true)
    assertEquals(metaData.ownDeletesAreVisible(ResultSet.TYPE_FORWARD_ONLY), false)
    assertEquals(metaData.ownInsertsAreVisible(ResultSet.TYPE_FORWARD_ONLY), false)
  }

  test("Statement.getResultSetConcurrency returns the concurrency the statement was created with") {
    val updatable = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)
    assertEquals(updatable.getResultSetConcurrency, ResultSet.CONCUR_UPDATABLE)
    val readOnly = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)
    assertEquals(readOnly.getResultSetConcurrency, ResultSet.CONCUR_READ_ONLY)
    assertEquals(connection.createStatement().getResultSetConcurrency, ResultSet.CONCUR_READ_ONLY)
  }
}
