package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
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
import org.mongodb.scala.bson.BsonTimestamp
import org.mongodb.scala.bson.BsonValue
import org.mongodb.scala.Document

class MongoDatabaseMetaDataTypesSuite extends BaseJdbcSuite {

  // builds a Document from pairs in order (the varargs Document.apply does not accept a pair sequence on Scala 3)
  private def bsonDocument(pairs: Seq[(String, BsonValue)]): Document = {
    val bson = new org.bson.BsonDocument()
    pairs.foreach {
      case (key, value) => bson.put(key, value)
    }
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

  test("RSMD reports an ObjectId as VARCHAR with the class of the getObject value") {
    assertEquals(typed.getColumnType(2), Types.VARCHAR)
    assertEquals(typed.getColumnTypeName(2), "VARCHAR")
    assertEquals(typed.getColumnClassName(2), "org.bson.types.ObjectId")
  }

  test("RSMD reports a decimal as DECIMAL with the class java.math.BigDecimal") {
    assertEquals(typed.getColumnType(6), Types.DECIMAL)
    assertEquals(typed.getColumnTypeName(6), "DECIMAL")
    assertEquals(typed.getColumnClassName(6), "java.math.BigDecimal")
  }

  test("RSMD reports a BSON timestamp as TIMESTAMP like a date") {
    val md = new MongoDbResultSetMetaData(null, bsonDocument(List("ts" -> (BsonTimestamp(1700000000, 1): BsonValue))))
    assertEquals(md.getColumnType(1), Types.TIMESTAMP)
    assertEquals(md.getColumnClassName(1), "java.sql.Timestamp")
  }

  test("getObject returns the class that the metadata reports") {
    val oid = new ObjectId()
    val doc = bsonDocument(
      List(
        "date"    -> (BsonDateTime(1700000000000L): BsonValue),
        "ts"      -> (BsonTimestamp(1700000000, 1): BsonValue),
        "decimal" -> (BsonDecimal128(Decimal128.parse("1.5")): BsonValue),
        "oid"     -> (BsonObjectId(oid): BsonValue)
      )
    )
    val resultSet = new MongoDbResultSet(null, List(doc), 10)
    assert(resultSet.next())
    val md = resultSet.getMetaData
    (1 to 4).foreach(
      i => assertEquals(resultSet.getObject(i).getClass.getName, md.getColumnClassName(i), md.getColumnLabel(i))
    )
    assertEquals(resultSet.getObject("decimal"), new java.math.BigDecimal("1.5"))
    assertEquals(resultSet.getObject("oid"), oid)
    assertEquals(resultSet.getString("oid"), oid.toHexString)
  }

  test("getColumns reports a Decimal128 field as DECIMAL") {
    val collection = "typesSuiteDecimals"
    val statement  = connection.createStatement()
    statement.executeUpdate("drop table " + collection)
    val prepared = connection.prepareStatement("insert into " + collection + " (_id, amount) values (1, ?)")
    prepared.setBigDecimal(1, new java.math.BigDecimal("1.5"))
    prepared.executeUpdate()
    val columns = connection.getMetaData.getColumns("%", "mongocamp-unit-test", collection, "amount")
    assert(columns.next())
    assertEquals(columns.getInt("DATA_TYPE"), Types.DECIMAL)
  }

  test("getTypeInfo lists TIMESTAMP and DECIMAL") {
    val resultSet = connection.getMetaData.getTypeInfo
    val types     = scala.collection.mutable.Set[Int]()
    val names     = scala.collection.mutable.Set[String]()
    while (resultSet.next()) {
      types += resultSet.getInt("DATA_TYPE")
      names += resultSet.getString("TYPE_NAME")
    }
    assert(names.contains("TIMESTAMP"))
    assert(!names.contains("DATE"))
    assert(types.contains(Types.TIMESTAMP))
    assert(types.contains(Types.DECIMAL))
  }

  test("a Timestamp read with getObject can be written back with setObject and read as java.util.Date") {
    val collection = "typesSuiteDates"
    connection.createStatement().executeUpdate("drop table " + collection)
    val source = connection.prepareStatement("insert into " + collection + " (_id, d) values (1, ?)")
    source.setTimestamp(1, new java.sql.Timestamp(1700000000000L))
    source.executeUpdate()
    val read = connection.createStatement().executeQuery("select d from " + collection)
    assert(read.next())
    val value = read.getObject(1)
    assert(value.isInstanceOf[java.sql.Timestamp])
    assertEquals(read.getObject(1, classOf[java.util.Date]).getTime, 1700000000000L)
    val write = connection.prepareStatement("insert into " + collection + " (_id, d) values (2, ?)")
    write.setObject(1, value)
    write.executeUpdate()
    val again = connection.createStatement().executeQuery("select d from " + collection + " where _id = 2")
    assert(again.next())
    assertEquals(again.getTimestamp(1).getTime, 1700000000000L)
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

  test("prepareStatement and prepareCall keep the requested concurrency") {
    val sql = "select 1 from people"
    assertEquals(connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE).getResultSetConcurrency, ResultSet.CONCUR_UPDATABLE)
    assertEquals(connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY).getResultSetConcurrency, ResultSet.CONCUR_READ_ONLY)
    assertEquals(connection.prepareCall(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE).getResultSetConcurrency, ResultSet.CONCUR_UPDATABLE)
    assertEquals(connection.prepareStatement(sql).getResultSetConcurrency, ResultSet.CONCUR_READ_ONLY)
  }

  test("updateRow is visible in the current row (ownUpdatesAreVisible)") {
    val collection = "typesSuiteUpdatable"
    connection.createStatement().executeUpdate("drop table " + collection)
    connection.createStatement().executeUpdate("insert into " + collection + " (_id, name) values (1, 'a')")
    val resultSet = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE).executeQuery("select _id, name from " + collection)
    assert(resultSet.next())
    resultSet.updateString("name", "b")
    resultSet.updateRow()
    assertEquals(resultSet.getString("name"), "b")
  }

  test("Statement.getResultSetConcurrency returns the concurrency the statement was created with") {
    val updatable = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)
    assertEquals(updatable.getResultSetConcurrency, ResultSet.CONCUR_UPDATABLE)
    val readOnly = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)
    assertEquals(readOnly.getResultSetConcurrency, ResultSet.CONCUR_READ_ONLY)
    assertEquals(connection.createStatement().getResultSetConcurrency, ResultSet.CONCUR_READ_ONLY)
  }
}
