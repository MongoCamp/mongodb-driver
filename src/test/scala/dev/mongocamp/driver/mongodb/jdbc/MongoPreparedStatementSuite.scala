package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import dev.mongocamp.driver.mongodb.jdbc.StoredParameter.stored
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import java.io.InputStream
import java.io.Reader
import java.sql.Date
import java.sql.SQLException
import java.sql.SQLFeatureNotSupportedException
import java.sql.Time
import java.sql.Timestamp
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonInt32
import org.bson.BsonString
import org.mongodb.scala.bson.BsonValue
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.Document
import scala.jdk.CollectionConverters._

class MongoPreparedStatementSuite extends BaseJdbcSuite {
  var preparedStatement: MongoPreparedStatement = null

  test("an unsupported sql command is reported as SQLFeatureNotSupportedException") {
    val cause     = new SqlCommandNotSupportedException("not supported function")
    val exception = MongoPreparedStatement.toSqlException(cause)
    assert(exception.isInstanceOf[SQLFeatureNotSupportedException])
    assertEquals(exception.getMessage, "not supported function")
    assert(exception.getCause eq cause)
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    preparedStatement = MongoPreparedStatement(connection.asInstanceOf[MongoJdbcConnection])
    val preparedStatement2 = MongoPreparedStatement(connection.asInstanceOf[MongoJdbcConnection])
    preparedStatement2.executeUpdate("DELETE FROM table_name WHERE column2 = 123;")
  }

  test("execute throws SQLException for unparsable SQL") {
    intercept[SQLException](preparedStatement.execute("selec * frm"))
  }

  test("execute throws SQLException for null SQL") {
    intercept[SQLException](preparedStatement.execute(null))
  }

  test("executeQuery throws SQLException for unsupported SQL") {
    intercept[SQLException](preparedStatement.executeQuery("unsupported SQL"))
  }

  private def columnNames(rs: java.sql.ResultSet): List[String] = {
    val md = rs.getMetaData
    (1 to md.getColumnCount).map(md.getColumnLabel).toList
  }

  private def prepareIdCollection(): Unit = {
    val st = connection.createStatement()
    st.executeUpdate("delete from id_detect_jdbc where user_id = 'u1'")
    st.executeUpdate("insert into id_detect_jdbc (user_id, name) values ('u1', 'n1')")
  }

  test("select of field user_id removes _id but keeps user_id") {
    prepareIdCollection()
    val rs = connection.createStatement().executeQuery("select user_id from id_detect_jdbc where user_id = 'u1'")
    assertEquals(rs.next(), true)
    assertEquals(rs.getString("user_id"), "u1")
    assert(!columnNames(rs).contains("_id"))
    assert(columnNames(rs).contains("user_id"))
  }

  test("select _id keeps _id") {
    prepareIdCollection()
    val rs = connection.createStatement().executeQuery("select _id from id_detect_jdbc where user_id = 'u1'")
    assertEquals(rs.next(), true)
    assert(columnNames(rs).contains("_id"))
    assert(rs.getString("_id").nonEmpty)
  }

  test("select qualified id_detect_jdbc._id keeps _id") {
    prepareIdCollection()
    val rs = connection.createStatement().executeQuery("select id_detect_jdbc._id, user_id from id_detect_jdbc where user_id = 'u1'")
    assertEquals(rs.next(), true)
    assert(rs.getString("_id").nonEmpty)
  }

  test("select _ID (upper case) keeps _id") {
    prepareIdCollection()
    val rs = connection.createStatement().executeQuery("select _ID from id_detect_jdbc where user_id = 'u1'")
    assertEquals(rs.next(), true)
    assert(columnNames(rs).map(_.toLowerCase).contains("_id"))
  }

  test("select name as _id (alias) keeps _id") {
    prepareIdCollection()
    val rs = connection.createStatement().executeQuery("select name as _id from id_detect_jdbc where user_id = 'u1'")
    assertEquals(rs.next(), true)
    assertEquals(rs.getString("_id"), "n1")
  }

  test("select * keeps the _id column") {
    prepareIdCollection()
    val rs = connection.createStatement().executeQuery("select * from id_detect_jdbc where user_id = 'u1'")
    assertEquals(rs.next(), true)
    assert(columnNames(rs).contains("_id"))
    assert(columnNames(rs).contains("user_id"))
    connection.createStatement().executeUpdate("delete from id_detect_jdbc where user_id = 'u1'")
  }

  test("setSql should set the SQL string") {
    preparedStatement.setSql("SELECT * FROM test")
    assertNotEquals(preparedStatement.executeQuery(), null)
  }

  test("setNull should set parameter to null") {
    preparedStatement.setNull(1, java.sql.Types.VARCHAR)
    assertEquals(stored(preparedStatement).getString(1), "null")
  }

  test("setBoolean should set boolean parameter") {
    preparedStatement.setBoolean(1, true)
    assert(stored(preparedStatement).getBoolean(1))
  }

  test("setByte should set byte parameter") {
    preparedStatement.setByte(1, 1.toByte)
    assertEquals(stored(preparedStatement).getByte(1), 1.toByte)
  }

  test("setShort should set short parameter") {
    preparedStatement.setShort(1, 1.toShort)
    assertEquals(stored(preparedStatement).getShort(1), 1.toShort)
  }

  test("setInt should set int parameter") {
    preparedStatement.setInt(1, 1)
    assertEquals(stored(preparedStatement).getInt(1), 1)
  }

  test("setLong should set long parameter") {
    preparedStatement.setLong(1, 1L)
    assertEquals(stored(preparedStatement).getLong(1), 1L)
  }

  test("setFloat should set float parameter") {
    preparedStatement.setFloat(1, 1.0f)
    assertEquals(stored(preparedStatement).getFloat(1), 1.0f)
  }

  test("setDouble should set double parameter") {
    preparedStatement.setDouble(1, 1.0)
    assertEquals(stored(preparedStatement).getDouble(1), 1.0)
  }

  test("setBigDecimal should set BigDecimal parameter") {
    preparedStatement.setBigDecimal(1, new java.math.BigDecimal("1.0"))
    assertEquals(stored(preparedStatement).getBigDecimal(1), new java.math.BigDecimal(1.0))
  }

  test("setString should set string parameter") {
    preparedStatement.setString(1, "test")
    assertEquals(stored(preparedStatement).getString(1), "test")
  }

  test("setBytes should set byte array parameter") {
    val bytes = Array[Byte](1.toByte, 2.toByte, 3.toByte)
    preparedStatement.setBytes(1, bytes)
    assertEquals(stored(preparedStatement).getBytes(1).toList, bytes.toList)
  }

  test("setDate should set date parameter") {
    val date = Date.valueOf("2021-01-01")
    preparedStatement.setDate(1, date)
    assertEquals(stored(preparedStatement).getDate(1), date)
  }

  private val storedInstant = java.time.Instant.parse("2021-01-01T00:00:00Z")

  private def withDefaultTimeZone(zoneId: String)(f: => Unit): Unit = {
    val defaultTimeZone = TimeZone.getDefault
    try {
      TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
      f
    }
    finally TimeZone.setDefault(defaultTimeZone)
  }

  private def calendar(zoneId: String): Calendar = Calendar.getInstance(TimeZone.getTimeZone(zoneId))

  test("getDate should return the date normalized to midnight in the default time zone") {
    withDefaultTimeZone("America/New_York") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(stored(preparedStatement).getDate(1).toString, "2020-12-31")
      assertEquals(stored(preparedStatement).getDate(1), Date.valueOf("2020-12-31"))
    }
    withDefaultTimeZone("Asia/Tokyo") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(stored(preparedStatement).getDate(1), Date.valueOf("2021-01-01"))
    }
  }

  test("getDate with calendar should use the time zone of the calendar") {
    withDefaultTimeZone("America/New_York") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(stored(preparedStatement).getDate(1, calendar("UTC")), Date.valueOf("2021-01-01"))
      assertEquals(stored(preparedStatement).getDate(1, calendar("America/Los_Angeles")), Date.valueOf("2020-12-31"))
      assertEquals(stored(preparedStatement).getDate(1, null), Date.valueOf("2020-12-31"))
    }
  }

  test("setDate with calendar should store midnight in the time zone of the calendar") {
    preparedStatement.setDate(1, Date.valueOf("2021-01-01"), calendar("UTC"))
    assertEquals(stored(preparedStatement).getString(1), "2021-01-01T00:00:00Z")
    assertEquals(stored(preparedStatement).getDate(1, calendar("UTC")), Date.valueOf("2021-01-01"))
    preparedStatement.setDate(1, Date.valueOf("2021-01-01"), calendar("Asia/Tokyo"))
    assertEquals(stored(preparedStatement).getString(1), "2020-12-31T15:00:00Z")
    assertEquals(stored(preparedStatement).getDate(1, calendar("Asia/Tokyo")), Date.valueOf("2021-01-01"))
    preparedStatement.setDate(1, Date.valueOf("2021-01-01"), null)
    assertEquals(stored(preparedStatement).getDate(1), Date.valueOf("2021-01-01"))
    preparedStatement.setDate(1, null, calendar("UTC"))
    assertEquals(stored(preparedStatement).getDate(1), null)
  }

  test("timestamp with calendar should keep the instant") {
    preparedStatement.setTimestamp(1, Timestamp.from(storedInstant), calendar("Asia/Tokyo"))
    assertEquals(stored(preparedStatement).getString(1), "2021-01-01T00:00:00Z")
    assertEquals(stored(preparedStatement).getTimestamp(1, calendar("America/New_York")).toInstant, storedInstant)
  }

  test("getTime should return the time on 1970-01-01 in the default time zone") {
    withDefaultTimeZone("America/New_York") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(stored(preparedStatement).getTime(1), Time.valueOf("19:00:00"))
      assertEquals(stored(preparedStatement).getTime(1).toString, "19:00:00")
    }
  }

  test("getTime with calendar should use the time zone of the calendar") {
    withDefaultTimeZone("America/New_York") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(stored(preparedStatement).getTime(1, calendar("UTC")), Time.valueOf("00:00:00"))
      assertEquals(stored(preparedStatement).getTime(1, calendar("Asia/Tokyo")), Time.valueOf("09:00:00"))
      assertEquals(stored(preparedStatement).getTime(1, null), Time.valueOf("19:00:00"))
    }
  }

  test("setTime with calendar should store the time on 1970-01-01 in the time zone of the calendar") {
    val time = Time.valueOf("10:15:30")
    preparedStatement.setTime(1, time, calendar("UTC"))
    assertEquals(stored(preparedStatement).getString(1), "1970-01-01T10:15:30Z")
    assertEquals(stored(preparedStatement).getTime(1, calendar("UTC")), time)
    preparedStatement.setTime(1, time, calendar("Asia/Tokyo"))
    assertEquals(stored(preparedStatement).getString(1), "1970-01-01T01:15:30Z")
    assertEquals(stored(preparedStatement).getTime(1, calendar("Asia/Tokyo")), time)
    preparedStatement.setTime(1, time, null)
    assertEquals(stored(preparedStatement).getTime(1), time)
    preparedStatement.setTime(1, null, calendar("UTC"))
    assertEquals(stored(preparedStatement).getTime(1), null)
  }

  test("date getters should return null for missing or invalid parameters") {
    preparedStatement.clearParameters()
    assertEquals(stored(preparedStatement).getDate(1), null)
    assertEquals(stored(preparedStatement).getDate(1, calendar("UTC")), null)
    assertEquals(stored(preparedStatement).getTime(1), null)
    assertEquals(stored(preparedStatement).getTimestamp(1), null)
    preparedStatement.setString(1, "no date")
    assertEquals(stored(preparedStatement).getDate(1), null)
    assertEquals(stored(preparedStatement).getTimestamp(1), null)
  }

  test("setObject should convert date values to ISO instant") {
    val millis = storedInstant.toEpochMilli
    List[Any](
      new java.util.Date(millis),
      new Date(millis),
      new Time(millis),
      new Timestamp(millis),
      storedInstant,
      storedInstant.atZone(java.time.ZoneId.of("Asia/Tokyo")),
      storedInstant.atOffset(java.time.ZoneOffset.ofHours(-5)),
      new org.joda.time.DateTime(millis),
      new org.joda.time.Instant(millis)
    ).foreach(
      value => {
        preparedStatement.setObject(1, value)
        assertEquals(stored(preparedStatement).getString(1), "2021-01-01T00:00:00Z", value.getClass.getName)
        assertEquals(stored(preparedStatement).getTimestamp(1).toInstant, storedInstant, value.getClass.getName)
      }
    )
  }

  test("setObject should convert local date values in the default time zone") {
    val localDate     = java.time.LocalDate.of(2021, 1, 1)
    val localDateTime = java.time.LocalDateTime.of(2021, 1, 1, 10, 15, 30)
    val zoneId        = java.time.ZoneId.systemDefault()
    preparedStatement.setObject(1, localDate)
    assertEquals(stored(preparedStatement).getString(1), localDate.atStartOfDay(zoneId).toInstant.toString)
    assertEquals(stored(preparedStatement).getDate(1), Date.valueOf(localDate))
    preparedStatement.setObject(1, localDateTime)
    assertEquals(stored(preparedStatement).getString(1), localDateTime.atZone(zoneId).toInstant.toString)
    preparedStatement.setObject(1, new org.joda.time.LocalDate(2021, 1, 1))
    assertEquals(stored(preparedStatement).getDate(1), Date.valueOf(localDate))
    preparedStatement.setObject(1, new org.joda.time.LocalDateTime(2021, 1, 1, 10, 15, 30))
    assertEquals(stored(preparedStatement).getString(1), localDateTime.atZone(zoneId).toInstant.toString)
  }

  test("setObject with UUID should find the document") {
    val statement = connection.prepareStatement("select name from `mongocamp-unit-test`.people where guid = ?")
    statement.setObject(1, UUID.fromString("38ede9f0-f8f7-4d78-98b9-c983eaeeac3f"))
    val result = statement.executeQuery()
    assert(result.next())
    assertEquals(result.getString("name"), "Latasha Mcmillan")
    assert(!result.next())
  }

  test("setDate with calendar should find the documents of the day") {
    val statement = connection.prepareStatement("select name from `mongocamp-unit-test`.people where registered >= ? and registered < ?")
    statement.setDate(1, Date.valueOf("2014-04-19"), calendar("UTC"))
    statement.setDate(2, Date.valueOf("2014-04-20"), calendar("UTC"))
    val result = statement.executeQuery()
    var count  = 0
    while (result.next())
      count += 1
    assertEquals(count, 3)
  }

  test("setTimestamp should find the document") {
    val statement = connection.prepareStatement("select name from `mongocamp-unit-test`.people where registered = ?")
    statement.setTimestamp(1, Timestamp.from(java.time.Instant.parse("2014-04-19T22:44:27Z")))
    val result = statement.executeQuery()
    assert(result.next())
    assertEquals(result.getString("name"), "Latasha Mcmillan")
    assert(!result.next())
  }

  test("setTime should set time parameter") {
    val time = Time.valueOf("10:15:30")
    preparedStatement.setTime(1, time)
    assertEquals(stored(preparedStatement).getTime(1), time)
  }

  test("setTimestamp should set timestamp parameter") {
    val timestamp = new Timestamp(System.currentTimeMillis())
    preparedStatement.setTimestamp(1, timestamp)
    assertEquals(stored(preparedStatement).getTimestamp(1), timestamp)
  }

  test("clearParameters should clear all parameters") {
    preparedStatement.setString(1, "test")
    preparedStatement.clearParameters()
    assertEquals(stored(preparedStatement).getString(1), null)
  }

  test("getConnection should return the connection") {
    assertEquals(preparedStatement.getConnection, connection)
  }

  test("getQueryTimeout should return the query timeout") {
    assertEquals(preparedStatement.getQueryTimeout, 10)
  }

  test("setQueryTimeout should set the query timeout") {
    preparedStatement.setQueryTimeout(20)
    assertEquals(preparedStatement.getQueryTimeout, 20)
  }

  test("getWarnings should return null") {
    assertEquals(preparedStatement.getWarnings, null)
  }

  test("clearWarnings should not throw exception") {
    preparedStatement.clearWarnings()
  }

  test("getResultSet should return the last result set") {
    assertNotEquals(preparedStatement.getResultSet, null)
  }

  test("getUpdateCount should return the last update count") {
    assertEquals(preparedStatement.getUpdateCount, -1)
    preparedStatement.executeUpdate(
      "INSERT INTO table_name (column1, column2, column3) VALUES ('value1', 123, '2022-01-01T00:00:00.000Z'), ('value2', 456, '2022-02-01T00:00:00.000Z');"
    )
    assertEquals(preparedStatement.getUpdateCount, 2)
    preparedStatement.executeUpdate("Update table_name SET column1 = 'value3' WHERE column2 = 123;")
    assertEquals(preparedStatement.getUpdateCount, 1)
    preparedStatement.executeUpdate("DELETE FROM table_name WHERE column2 = 123;")
    assertEquals(preparedStatement.getUpdateCount, 1)
  }

  test("getMoreResults should return false") {
    assert(!preparedStatement.getMoreResults)
  }

  test("getFetchDirection should return FETCH_FORWARD") {
    assertEquals(preparedStatement.getFetchDirection, java.sql.ResultSet.FETCH_FORWARD)
  }

  test("getFetchSize should default to 0 and accept its own value in setFetchSize") {
    assertEquals(preparedStatement.getFetchSize, 0)
    preparedStatement.setFetchSize(preparedStatement.getFetchSize)
    assertEquals(preparedStatement.getFetchSize, 0)
  }

  test("getResultSetType should return TYPE_FORWARD_ONLY") {
    assertEquals(preparedStatement.getResultSetType, java.sql.ResultSet.TYPE_FORWARD_ONLY)
  }

  test("getGeneratedKeys should return an empty result set") {
    assert(!preparedStatement.getGeneratedKeys.next())
  }

  test("getResultSetHoldability should return HOLD_CURSORS_OVER_COMMIT") {
    assertEquals(preparedStatement.getResultSetHoldability, java.sql.ResultSet.HOLD_CURSORS_OVER_COMMIT)
  }

  test("isPoolable should return false") {
    assert(!preparedStatement.isPoolable)
  }

  test("isCloseOnCompletion should return false") {
    assert(!preparedStatement.isCloseOnCompletion)
  }

  test("wasNull throws SQLFeatureNotSupportedException (no OUT parameters)") {
    intercept[SQLFeatureNotSupportedException](preparedStatement.wasNull())
  }

  test("getObject should return the parameter value") {
    preparedStatement.setString(1, "test")
    assertEquals(stored(preparedStatement).getObject(1), "test")
  }

  test("getURL should return the URL parameter") {
    preparedStatement.setString(1, "http://example.com")
    assertEquals(stored(preparedStatement).getURL(1), java.net.URI.create("http://example.com").toURL)
  }

  test("setObject should store AtomicInteger, AtomicLong and BigInteger as numbers") {
    preparedStatement.setObject(1, new java.util.concurrent.atomic.AtomicInteger(5))
    assertEquals(stored(preparedStatement).getString(1), "5")
    preparedStatement.setObject(1, new java.util.concurrent.atomic.AtomicLong(6))
    assertEquals(stored(preparedStatement).getString(1), "6")
    preparedStatement.setObject(1, new java.math.BigInteger("12345678901234567890"))
    assertEquals(stored(preparedStatement).getString(1), "12345678901234567890")
  }

  test("setFetchDirection accepts FETCH_FORWARD and rejects other directions") {
    preparedStatement.setFetchDirection(java.sql.ResultSet.FETCH_FORWARD)
    intercept[SQLException](preparedStatement.setFetchDirection(java.sql.ResultSet.FETCH_REVERSE))
    intercept[SQLException](preparedStatement.setFetchDirection(java.sql.ResultSet.FETCH_UNKNOWN))
  }

  test("setObject should return an string") {
    preparedStatement.setObject(1, "value")
    assertEquals(stored(preparedStatement).getString(1), "value")
    preparedStatement.setObject(1, "value1", java.sql.Types.VARCHAR)
    assertEquals(stored(preparedStatement).getString(1), "value1")
    preparedStatement.setObject(1, "value2", java.sql.Types.VARCHAR, 0)
    assertEquals(stored(preparedStatement).getString(1), "value2")
    preparedStatement.setObject(1, null)
    assertEquals(stored(preparedStatement).getString(1), "null")
    preparedStatement.setObject(1, List(1, 2, 3))
    assertEquals(stored(preparedStatement).getString(1), "[1,2,3]")
    preparedStatement.setObject(1, List("hallo", "world"))
    assertEquals(stored(preparedStatement).getString(1), "[\"hallo\",\"world\"]")
  }

  test("set URL should set the URL parameter") {
    preparedStatement.setURL(1, java.net.URI.create("http://example.com").toURL)
    assertEquals(stored(preparedStatement).getURL(1), java.net.URI.create("http://example.com").toURL)
    assertEquals(stored(preparedStatement).getString(1), "http://example.com")
  }

  import java.sql.SQLFeatureNotSupportedException

  test("All unsupported methods should throw SQLFeatureNotSupportedException") {
    val preparedStatement = new MongoPreparedStatement(connection.asInstanceOf[MongoJdbcConnection])

    def assertThrowsFeatureNotSupportedException(f: => Unit): Unit = {
      intercept[SQLFeatureNotSupportedException](f)
    }

    assertThrowsFeatureNotSupportedException(preparedStatement.getString("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getBoolean("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getByte("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getShort("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getInt("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getLong("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getFloat("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getDouble("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getBytes("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getDate("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getTime("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getTimestamp("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getObject("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getBigDecimal("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getObject("param", classOf[Any]))
    assertThrowsFeatureNotSupportedException(preparedStatement.getRef("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getBlob("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getClob("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getArray("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getDate("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.getTime("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.getTimestamp("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.getURL("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getRowId(1))
    assertThrowsFeatureNotSupportedException(preparedStatement.getRowId("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.setRowId("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNString("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNCharacterStream("param", null, 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNClob("param", null.asInstanceOf[java.sql.NClob]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setClob("param", null, 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBlob("param", null, 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNClob("param", null, 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.getNClob(1))
    assertThrowsFeatureNotSupportedException(preparedStatement.getNClob("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.setSQLXML("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.getSQLXML(1))
    assertThrowsFeatureNotSupportedException(preparedStatement.getSQLXML("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getNString(1))
    assertThrowsFeatureNotSupportedException(preparedStatement.getNString("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getNCharacterStream(1))
    assertThrowsFeatureNotSupportedException(preparedStatement.getNCharacterStream("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.getCharacterStream(1))
    assertThrowsFeatureNotSupportedException(preparedStatement.getCharacterStream("param"))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBlob("param", null.asInstanceOf[java.sql.Blob]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setClob("param", null.asInstanceOf[java.sql.NClob]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setAsciiStream("param", null, 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBinaryStream("param", null, 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.setCharacterStream("param", null, 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.setAsciiStream("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBinaryStream("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setCharacterStream("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNCharacterStream("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setClob("param", null.asInstanceOf[java.sql.NClob]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBlob("param", null.asInstanceOf[java.sql.Blob]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNClob("param", null.asInstanceOf[java.sql.NClob]))
    assertThrowsFeatureNotSupportedException(preparedStatement.getObject(1, classOf[Any]))
    assertThrowsFeatureNotSupportedException(preparedStatement.getObject("param", classOf[Any]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setURL("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNull("param", 0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBoolean("param", false))
    assertThrowsFeatureNotSupportedException(preparedStatement.setByte("param", 0.toByte))
    assertThrowsFeatureNotSupportedException(preparedStatement.setShort("param", 0.toShort))
    assertThrowsFeatureNotSupportedException(preparedStatement.setInt("param", 0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setLong("param", 0L))
    assertThrowsFeatureNotSupportedException(preparedStatement.setFloat("param", 0.0f))
    assertThrowsFeatureNotSupportedException(preparedStatement.setDouble("param", 0.0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBigDecimal("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setString("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBytes("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setDate("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setTime("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setTimestamp("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setAsciiStream("param", null, 0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBinaryStream("param", null, 0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setObject("param", null, 0, 0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setObject("param", null, 0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setObject("param", null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setCharacterStream("param", null, 0))
    assertThrowsFeatureNotSupportedException(preparedStatement.setDate("param", null, null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setTime("param", null, null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setTimestamp("param", null, null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNull("param", 0, null))
    assertThrowsFeatureNotSupportedException(preparedStatement.setClob("param", null.asInstanceOf[Reader]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setNClob("param", null.asInstanceOf[Reader]))
    assertThrowsFeatureNotSupportedException(preparedStatement.setBlob("param", null.asInstanceOf[InputStream]))
  }

  test("set values should not throw exception") {
    preparedStatement.setDate(1, new Date(0), Calendar.getInstance())
    preparedStatement.setTime(1, new Time(0), Calendar.getInstance())
    preparedStatement.setTimestamp(1, new Timestamp(0), Calendar.getInstance())
    preparedStatement.setNull(1, 0, "typeName")
    preparedStatement.setURL(1, java.net.URI.create("http://example.com").toURL)
    preparedStatement.setNString(1, null)
    preparedStatement.setCharacterStream(1, null, 0)
    preparedStatement.setNCharacterStream(1, null, 0L)
    preparedStatement.setNCharacterStream(1, null)
    preparedStatement.setCharacterStream(1, null, 0L)
    preparedStatement.setCharacterStream(1, null)
    preparedStatement.setClob(1, null.asInstanceOf[java.sql.Clob])
    preparedStatement.setNClob(1, null.asInstanceOf[java.sql.NClob])
    preparedStatement.setClob(1, null, 0L)
    preparedStatement.setNClob(1, null, 0L)
    preparedStatement.setClob(1, null.asInstanceOf[Reader])
    preparedStatement.setNClob(1, null.asInstanceOf[Reader])
    assertEquals(preparedStatement.getMetaData, null)
  }

  test("setNString, setCharacterStream and setClob bind the text as string literal") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setNString(1, "O'Neil")
    assertEquals(stored(ps).getString(1), "O'Neil")
    ps.setCharacterStream(1, new java.io.StringReader("reader"), 6)
    assertEquals(stored(ps).getString(1), "reader")
    ps.setNCharacterStream(1, new java.io.StringReader("nreader"))
    assertEquals(stored(ps).getString(1), "nreader")
    ps.setClob(1, new java.io.StringReader("clob"), 4L)
    assertEquals(stored(ps).getString(1), "clob")
    ps.setNClob(1, new java.io.StringReader("nclob"))
    assertEquals(stored(ps).getString(1), "nclob")
    // characterization: a null parameter is stored as the SQL text "null"
    ps.setNString(1, null)
    assertEquals(stored(ps).getString(1), "null")
  }

  test("getString of a bound parameter keeps quotes inside the value") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setString(1, "it's a 'test'")
    assertEquals(stored(ps).getString(1), "it's a 'test'")
    ps.setTimestamp(1, new Timestamp(0))
    assertEquals(stored(ps).getString(1), "1970-01-01T00:00:00Z")
  }

  test("setCharacterStream and setClob with a length read at most that many characters") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setCharacterStream(1, new java.io.StringReader("abcdef"), 3)
    assertEquals(stored(ps).getString(1), "abc")
    ps.setCharacterStream(1, new java.io.StringReader("abcdef"), 3L)
    assertEquals(stored(ps).getString(1), "abc")
    ps.setClob(1, new java.io.StringReader("abcdef"), 2L)
    assertEquals(stored(ps).getString(1), "ab")
    ps.setNClob(1, new java.io.StringReader("abcdef"), 4L)
    assertEquals(stored(ps).getString(1), "abcd")
    ps.setNCharacterStream(1, new java.io.StringReader("abcdef"), 0L)
    assertEquals(stored(ps).getString(1), "")
    ps.setClob(1, new java.io.StringReader("abc"), 10L)
    assertEquals(stored(ps).getString(1), "abc")
  }

  test("setObject binds java.util.Collection and object arrays like a Scala Iterable") {
    preparedStatement.setObject(1, java.util.List.of("a", "b"))
    assertEquals(stored(preparedStatement).getString(1), "[\"a\",\"b\"]")
    preparedStatement.setObject(1, new java.util.LinkedHashSet[String](java.util.Arrays.asList("a", "b")))
    assertEquals(stored(preparedStatement).getString(1), "[\"a\",\"b\"]")
    preparedStatement.setObject(1, java.util.List.of(1, 2, 3))
    assertEquals(stored(preparedStatement).getString(1), "[1,2,3]")
    preparedStatement.setObject(1, Array("a", "b"))
    assertEquals(stored(preparedStatement).getString(1), "[\"a\",\"b\"]")
    preparedStatement.setObject(1, Array(1, 2, 3))
    assertEquals(stored(preparedStatement).getString(1), "[1,2,3]")
  }

  test("characterization: setObject keeps Array[Byte] as bytes") {
    preparedStatement.setObject(1, Array[Byte](1, 2, 3))
    assertEquals(stored(preparedStatement).getString(1), "[1,2,3]")
  }

  test("setObject with a java.util.Collection or array containing a single quote behaves like an Iterable") {
    def render(x: Any): String = {
      preparedStatement.setObject(1, x)
      stored(preparedStatement).getString(1)
    }
    val expected = render(List("it's"))
    assertEquals(render(java.util.List.of("it's")), expected)
    assertEquals(render(Array("it's")), expected)
  }

  test("setObject with an Iterable with SQL-like text cannot alter a DELETE") {
    val before = PersonDAO.count().result()
    val del    = newStatement("DELETE FROM people WHERE name = ? AND guid = ?")
    del.setObject(1, List("a\"] OR 1=1 --"))
    del.setString(2, "no-such-guid")
    assertEquals(del.executeUpdate(), 0)
    assertEquals(PersonDAO.count().result(), before)
  }

  test("setNString with quote cannot alter the statement") {
    val before = PersonDAO.count().result()
    val ps     = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setNString(1, "x' OR name <> '")
    assertEquals(ps.executeQuery().next(), false)
    assertEquals(PersonDAO.count().result(), before)
  }

  test("unsupported parameter types throw SQLFeatureNotSupportedException instead of being ignored") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    assertThrowsFeatureNotSupportedException(ps.setRef(1, null))
    assertThrowsFeatureNotSupportedException(ps.setBlob(1, null.asInstanceOf[java.sql.Blob]))
    assertThrowsFeatureNotSupportedException(ps.setBlob(1, null.asInstanceOf[InputStream]))
    assertThrowsFeatureNotSupportedException(ps.setBlob(1, null, 0L))
    assertThrowsFeatureNotSupportedException(ps.setRowId(1, null))
    assertThrowsFeatureNotSupportedException(ps.setSQLXML(1, null))
    assertThrowsFeatureNotSupportedException(ps.setArray(1, null))
    assertThrowsFeatureNotSupportedException(ps.setAsciiStream(1, null, 0))
    assertThrowsFeatureNotSupportedException(ps.setAsciiStream(1, null, 0L))
    assertThrowsFeatureNotSupportedException(ps.setAsciiStream(1, null))
    assertThrowsFeatureNotSupportedException(ps.setUnicodeStream(1, null, 0))
    assertThrowsFeatureNotSupportedException(ps.setBinaryStream(1, null, 0))
    assertThrowsFeatureNotSupportedException(ps.setBinaryStream(1, null, 0L))
    assertThrowsFeatureNotSupportedException(ps.setBinaryStream(1, null))
  }

  test("a batch with a SELECT entry is rejected by executeBatch") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setString(1, "nobody")
    ps.addBatch()
    ps.addBatch("select * from people")
    intercept[java.sql.BatchUpdateException](ps.executeBatch())
    ps.clearBatch()
  }

  test("execute sets the last result set") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setString(1, "nobody")
    assertEquals(ps.execute(), true)
    assert(ps.getResultSet != null)
    assertEquals(ps.getResultSet.next(), false)
  }

  private def assertThrowsFeatureNotSupportedException(f: => Any): Unit = {
    intercept[java.sql.SQLFeatureNotSupportedException](f)
  }

  private def newStatement(sql: String): MongoPreparedStatement = {
    val ps = MongoPreparedStatement(connection.asInstanceOf[MongoJdbcConnection])
    ps.setSql(sql)
    ps
  }

  test("setString with injection payload matches no rows and deletes nothing") {
    val before = PersonDAO.count().result()
    val ps     = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setString(1, "x' OR name <> '")
    assertEquals(ps.executeQuery().next(), false)
    assertEquals(PersonDAO.count().result(), before)
  }

  test("setString with injection payload cannot widen a DELETE") {
    val before = PersonDAO.count().result()
    val ps     = newStatement("DELETE FROM people WHERE name = ?")
    ps.setString(1, "x' OR name <> '")
    assertEquals(ps.executeUpdate(), 0)
    assertEquals(PersonDAO.count().result(), before)
  }

  test("setString with question mark, line and block comment sequences cannot alter the statement") {
    val before = PersonDAO.count().result()
    Seq("x' OR name = ? --", "x' /* ", "*/ OR '1'='1", "?", "--").foreach {
      payload =>
        val ps = newStatement("SELECT * FROM people WHERE name = ? AND email = ?")
        ps.setString(1, payload)
        ps.setString(2, payload)
        assertEquals(ps.executeQuery().next(), false, payload)
    }
    assertEquals(PersonDAO.count().result(), before)
  }

  test("setString with quote finds the matching row") {
    val victim = PersonDAO.find().resultList().head.copy(guid = "jdbc-oneil-target", name = "O'Neil", _id = new ObjectId())
    PersonDAO.insertOne(victim).result()
    try {
      val ps = newStatement("SELECT * FROM people WHERE name = ?")
      ps.setString(1, "O'Neil")
      val rs = ps.executeQuery()
      assert(rs.next())
      assertEquals(rs.getString("guid"), "jdbc-oneil-target")
    }
    finally
      PersonDAO.deleteOne(equal("guid", "jdbc-oneil-target")).result()
  }

  test("setString(null) binds SQL NULL, setString(\"null\") binds the text") {
    val victim = PersonDAO.find().resultList().head.copy(guid = "jdbc-null-text-target", name = "null", _id = new ObjectId())
    PersonDAO.insertOne(victim).result()
    try {
      val text = newStatement("SELECT * FROM people WHERE name = ?")
      text.setString(1, "null")
      val rs = text.executeQuery()
      assert(rs.next())
      assertEquals(rs.getString("guid"), "jdbc-null-text-target")

      // H3: a comparison with NULL is never true, it is rejected instead of silently matching nothing
      val nul = newStatement("SELECT * FROM people WHERE name = ?")
      nul.setString(1, null)
      val error = intercept[SQLException](nul.executeQuery())
      assert(error.getMessage.contains("IS NULL"), error.getMessage)

      // as the value of an INSERT or UPDATE SET, setString(null) still stores NULL
      val insert = newStatement("INSERT INTO prepared_string_null (name, note) VALUES (?, ?)")
      insert.setString(1, "n1")
      insert.setString(2, null)
      insert.executeUpdate()
      val stored = provider.dao("prepared_string_null").find().resultList().head.toBsonDocument
      assertEquals(stored.getString("name").getValue, "n1")
      assert(stored.containsKey("note") && stored.get("note").isNull, stored.toString)
      val update = newStatement("UPDATE prepared_string_null SET name = ? WHERE name = 'n1'")
      update.setString(1, null)
      update.executeUpdate()
      val updated = provider.dao("prepared_string_null").find().resultList().head.toBsonDocument
      assert(updated.containsKey("name") && updated.get("name").isNull, updated.toString)
    }
    finally {
      PersonDAO.deleteOne(equal("guid", "jdbc-null-text-target")).result()
      provider.dao("prepared_string_null").drop().result()
    }
  }

  test("setObject(String) is quoted too") {
    val before = PersonDAO.count().result()
    val ps     = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setObject(1, "x' OR name <> '")
    assertEquals(ps.executeQuery().next(), false)
    assertEquals(PersonDAO.count().result(), before)
  }

  test("setObject with StringBuilder, Character and enum values is quoted") {
    val before = PersonDAO.count().result()
    Seq[Any](
      new StringBuilder("x' OR name <> '"),
      new java.lang.StringBuilder("x' OR name <> '"),
      java.lang.Character.valueOf('\''),
      java.util.concurrent.TimeUnit.SECONDS
    )
      .foreach {
        payload =>
          val ps = newStatement("SELECT * FROM people WHERE name = ?")
          ps.setObject(1, payload)
          assertEquals(ps.executeQuery().next(), false, payload.toString)
          val del = newStatement("DELETE FROM people WHERE name = ?")
          del.setObject(1, payload)
          assertEquals(del.executeUpdate(), 0, payload.toString)
      }
    assertEquals(PersonDAO.count().result(), before)
  }

  test("setObject with Iterable keeps rendering safe values (characterization)") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setObject(1, List("it's", "back\\slash\\", "line\nbreak"))
    assertEquals(stored(ps).getString(1), "[\"it's\",\"back\\\\slash\\\\\",\"line\\nbreak\"]")
    ps.setObject(1, Array[Byte](1, 2, 3))
    assertEquals(stored(ps).getString(1), "[1,2,3]")
  }

  private def renderParameter(x: Any): String = {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setObject(1, x)
    stored(ps).getString(1)
  }

  private def jList(xs: Any*): java.util.List[Any] = {
    val list = new java.util.ArrayList[Any]()
    xs.foreach(
      x => list.add(x)
    )
    list
  }

  test("setObject renders nested java.util.Collection like the equivalent nested Scala Seq") {
    val expected = renderParameter(List(List(1, 2), List(3)))
    assertEquals(expected, "[[1,2],[3]]")
    assertEquals(renderParameter(jList(jList(1, 2), jList(3))), expected)
    assertEquals(renderParameter(jList(new java.util.LinkedHashSet[Any](jList(1, 2)), jList(3))), expected)
    assertEquals(renderParameter(List(jList(1, 2), List(3))), expected)
    assertEquals(renderParameter(jList(List(1, 2), jList(3))), expected)
    assertEquals(renderParameter(jList(jList(jList("a")), jList())), renderParameter(List(List(List("a")), List())))
  }

  test("setObject renders Java object and primitive arrays at any depth like the equivalent nested Scala Seq") {
    val expected = renderParameter(List(List(1, 2), List(3)))
    assertEquals(renderParameter(Array(Array(1, 2), Array(3))), expected)
    assertEquals(renderParameter(Array[Any](Array(1, 2), Array(3))), expected)
    assertEquals(renderParameter(Array[Any](jList(1, 2), Array(3))), expected)
    assertEquals(renderParameter(jList(Array(1, 2), Array(3))), expected)
    assertEquals(renderParameter(List(Array(1, 2), Array(3))), expected)
    assertEquals(renderParameter(Array(Array(1L, 2L), Array(3L))), expected)
    assertEquals(renderParameter(Array(Array(1.5d), Array[Double]())), renderParameter(List(List(1.5d), List())))
    assertEquals(renderParameter(Array(Array(true, false))), renderParameter(List(List(true, false))))
    assertEquals(renderParameter(Array(Array("a", "b"))), renderParameter(List(List("a", "b"))))
    assertEquals(renderParameter(Array[Any](Array[Byte](1, 2))), renderParameter(List(List[Byte](1, 2))))
    assertEquals(renderParameter(jList(jList(jList(Array(1))))), renderParameter(List(List(List(List(1))))))
  }

  test("setObject renders empty and null elements of nested Java values like the Scala path") {
    assertEquals(renderParameter(jList()), renderParameter(List()))
    assertEquals(renderParameter(Array[Any]()), renderParameter(List()))
    assertEquals(renderParameter(jList(jList(), jList())), renderParameter(List(List(), List())))
    assertEquals(renderParameter(jList(null, jList(null))), renderParameter(List(null, List(null))))
    assertEquals(renderParameter(Array[Any](null, Array[Any](null))), renderParameter(List(null, List(null))))
    assertEquals(renderParameter(jList(jList(1, null), jList(Array[Any](null, "a")))), renderParameter(List(List(1, null), List(List(null, "a")))))
  }

  test("setObject renders java.util.Map like the equivalent Scala Map, also nested") {
    val m = new java.util.LinkedHashMap[String, Any]()
    m.put("a", 1)
    m.put("b", jList(1, 2))
    assertEquals(renderParameter(m), renderParameter(Map("a" -> 1, "b" -> List(1, 2))))
    assertEquals(renderParameter(jList(m)), renderParameter(List(Map("a" -> 1, "b" -> List(1, 2)))))
    assertEquals(renderParameter(Array[Any](m)), renderParameter(List(Map("a" -> 1, "b" -> List(1, 2)))))
    val nested = new java.util.LinkedHashMap[String, Any]()
    nested.put("x", m)
    assertEquals(renderParameter(jList(nested)), renderParameter(List(Map("x" -> Map("a" -> 1, "b" -> List(1, 2))))))
    assertEquals(renderParameter(new java.util.HashMap[String, Any]()), renderParameter(Map[String, Any]()))
  }

  test("characterization: nested Java values run through the SQL layer exactly like the equivalent Scala value") {
    def outcome(x: Any): String = {
      val ps = newStatement("SELECT * FROM people WHERE name = ?")
      try {
        ps.setObject(1, x)
        val rs = ps.executeQuery()
        var n  = 0
        while (rs.next()) n += 1
        s"rows=$n"
      }
      catch {
        case e: Exception => s"${e.getClass.getName}: ${e.getMessage}"
      }
    }
    val scalaOutcome = outcome(List(List("a", "b"), List("c")))
    assert(scalaOutcome.startsWith("rows=") || scalaOutcome.contains("SQLException"), scalaOutcome)
    assertEquals(outcome(jList(jList("a", "b"), jList("c"))), scalaOutcome)
    assertEquals(outcome(Array(Array("a", "b"), Array("c"))), scalaOutcome)
  }

  test("setObject renders a top-level map as a JSON object, Java and Scala") {
    val m = new java.util.LinkedHashMap[String, Any]()
    m.put("a", 1)
    m.put("b", jList(1, 2))
    assertEquals(renderParameter(m), "{\"a\":1,\"b\":[1,2]}")
    assertEquals(renderParameter(Map("a" -> 1, "b" -> List(1, 2))), "{\"a\":1,\"b\":[1,2]}")
    assertEquals(renderParameter(List(Map("a" -> 1))), "[{\"a\":1}]")
  }

  test("setObject renders a nested mutable Scala Map like an immutable one") {
    val mutableMap = scala.collection.mutable.LinkedHashMap[String, Any]("a" -> 1, "b" -> List(1, 2))
    assertEquals(renderParameter(List(mutableMap)), renderParameter(List(Map("a" -> 1, "b" -> List(1, 2)))))
    assertEquals(renderParameter(mutableMap), "{\"a\":1,\"b\":[1,2]}")
  }

  test("setObject rejects self-referencing and very deeply nested values with a SQLException") {
    val ps   = newStatement("SELECT * FROM people WHERE name = ?")
    val self = new java.util.ArrayList[Any]()
    self.add(self)
    self.add(self)
    intercept[SQLException](ps.setObject(1, self))
    val array = new Array[Any](1)
    array(0) = array
    intercept[SQLException](ps.setObject(1, array))
    val selfMap = new java.util.HashMap[String, Any]()
    selfMap.put("m", selfMap)
    intercept[SQLException](ps.setObject(1, selfMap))
    var deep: Any = "x"
    (1 to 5000).foreach(
      _ => deep = jList(deep)
    )
    intercept[SQLException](ps.setObject(1, deep))
    var deepArray: Any = "x"
    (1 to 5000).foreach(
      _ => deepArray = Array[Any](deepArray)
    )
    intercept[SQLException](ps.setObject(1, deepArray))
  }

  test("setObject accepts the same collection twice (no cycle)") {
    val shared = jList(1, 2)
    assertEquals(renderParameter(jList(shared, shared)), "[[1,2],[1,2]]")
  }

  test("setObject rejects Java map keys that render to the same text") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    val m  = new java.util.LinkedHashMap[Any, Any]()
    m.put(1, "a")
    m.put("1", "b")
    intercept[SQLException](ps.setObject(1, m))
    intercept[SQLException](ps.setObject(1, jList(m)))
  }

  // ---- Document parameters (acceptance criterion: a Document behaves like the equivalent Map) ----

  test("a document parameter in the ON condition of a JOIN is rejected with an SQLException") {
    val ps = newStatement("SELECT p.name FROM people p JOIN people q ON p.id = ?")
    ps.setObject(1, Map("a" -> 1))
    intercept[SQLException](ps.executeQuery())
  }

  test("a date parameter in CONCAT is rejected with an SQLException") {
    val ps = newStatement("INSERT INTO insert_concat_date (v) VALUES (CONCAT('a', ?))")
    ps.setTimestamp(1, new Timestamp(0L))
    intercept[SQLException](ps.executeUpdate())
  }

  test("UPDATE ... SET c = a || ' ' || b merges two columns of stored data (Liquibase mergeColumns)") {
    newStatement("DELETE FROM merge_columns_jdbc").executeUpdate()
    assertEquals(newStatement("INSERT INTO merge_columns_jdbc (a, b) VALUES ('Main', 12), ('Side', 7)").executeUpdate(), 2)
    newStatement("UPDATE merge_columns_jdbc SET c = a || ' ' || b").executeUpdate()
    val rs     = newStatement("SELECT c FROM merge_columns_jdbc ORDER BY c").executeQuery()
    val values = Iterator
      .continually(rs.next())
      .takeWhile(identity)
      .map(
        _ => rs.getString("c")
      )
      .toList
    assertEquals(values, List("Main 12", "Side 7"))
  }

  test("setObject renders a Document like the equivalent Map") {
    assertEquals(renderParameter(Map("a" -> 1, "b" -> "x")), """{"a":1,"b":"x"}""")
    assertEquals(renderParameter(Document("a" -> 1, "b" -> "x")), renderParameter(Map("a" -> 1, "b" -> "x")))
    assertEquals(renderParameter(Document("a" -> 1, "b" -> "x")), """{"a":1,"b":"x"}""")
    assertEquals(renderParameter(Document()), "{}")
    assertEquals(renderParameter(List(Document("k" -> 1))), """[{"k":1}]""")
    assertEquals(renderParameter(Map("d" -> Document("k" -> Document("z" -> true)))), """{"d":{"k":{"z":true}}}""")
    assertEquals(renderParameter(jList(Document("k" -> 1))), """[{"k":1}]""")
    assertEquals(renderParameter(Array[Any](Document("k" -> 1))), """[{"k":1}]""")
  }

  test("setObject renders a mutable Document like the immutable one") {
    val mutableDocument = org.mongodb.scala.bson.collection.mutable.Document("a" -> 1, "b" -> "x")
    assertEquals(renderParameter(mutableDocument), """{"a":1,"b":"x"}""")
    assertEquals(renderParameter(List(mutableDocument)), """[{"a":1,"b":"x"}]""")
  }

  test("setObject keeps the key order of a Document") {
    val keys = List("k6", "k5", "k4", "k3", "k2", "k1")
    assertEquals(
      renderParameter(
        Document(
          keys.map(
            k => k -> (new BsonInt32(1): BsonValue)
          )
        )
      ),
      keys
        .map(
          k => s""""$k":1"""
        )
        .mkString("{", ",", "}")
    )
  }

  test("setObject renders a Document with ObjectId, date, Decimal128, nested document and array like the equivalent Map") {
    val id       = new ObjectId("507f1f77bcf86cd799439011")
    val decimal  = new org.bson.types.Decimal128(new java.math.BigDecimal("1.50"))
    val document = Document(
      "id"  -> new org.bson.BsonObjectId(id),
      "d"   -> new org.bson.BsonDateTime(0L),
      "dec" -> new org.bson.BsonDecimal128(decimal),
      "sub" -> Document("b" -> "x"),
      "arr" -> new BsonArray(java.util.Arrays.asList(new BsonInt32(1), new BsonString("y")))
    )
    val rendered = renderParameter(document)
    assert(rendered.contains(""""id":"507f1f77bcf86cd799439011""""), rendered)
    assert(rendered.contains(""""sub":{"b":"x"}"""), rendered)
    assert(rendered.contains(""""arr":[1,"y"]"""), rendered)
    val equivalent = renderParameter(
      scala.collection.immutable.ListMap("id" -> id, "d" -> new java.util.Date(0L), "dec" -> decimal, "sub" -> Map("b" -> "x"), "arr" -> List(1, "y"))
    )
    assertEquals(rendered, equivalent)
  }

  test("setObject renders org.bson.Document, BsonDocument and BsonArray as JSON (characterization: toScalaValue converts them as java Map/Collection)") {
    val bsonDocument = new org.bson.Document("a", 1).append("b", "x")
    assertEquals(renderParameter(bsonDocument), """{"a":1,"b":"x"}""")
    assertEquals(renderParameter(new BsonDocument("a", new BsonInt32(1))), """{"a":1}""")
    assertEquals(renderParameter(new BsonArray(java.util.Arrays.asList(new BsonInt32(1), new BsonString("x")))), """[1,"x"]""")
    assertEquals(renderParameter(new BsonDocument()), "{}")
    assertEquals(renderParameter(List(new BsonDocument("a", new BsonInt32(1)))), """[{"a":1}]""")
  }

  test("setObject keeps the key order of org.bson.Document and BsonDocument with more than four keys") {
    val keys     = List("k6", "k5", "k4", "k3", "k2", "k1")
    val expected = keys
      .map(
        k => s""""$k":1"""
      )
      .mkString("{", ",", "}")
    val bsonDocument = new org.bson.Document()
    val rawBson      = new BsonDocument()
    keys.foreach {
      k =>
        bsonDocument.append(k, 1)
        rawBson.append(k, new BsonInt32(1))
    }
    assertEquals(renderParameter(bsonDocument), expected)
    assertEquals(renderParameter(rawBson), expected)
  }

  test("setObject with a Document and a target sql type renders like setObject without it") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setObject(1, Document("a" -> 1), java.sql.Types.OTHER)
    assertEquals(stored(ps).getString(1), """{"a":1}""")
    ps.setObject(1, Document("a" -> 1), java.sql.Types.JAVA_OBJECT)
    assertEquals(stored(ps).getString(1), """{"a":1}""")
  }

  test("a very deeply nested BsonDocument or Document in a Map is rejected with a SQLException, not a StackOverflowError (characterization)") {
    val ps                 = newStatement("SELECT * FROM people WHERE name = ?")
    var deep: BsonDocument = new BsonDocument("k", new BsonInt32(1))
    (1 to 5000).foreach(
      _ => deep = new BsonDocument("k", deep)
    )
    intercept[SQLException](ps.setObject(1, deep))
    var deepMap: Any = Document("k" -> 1)
    (1 to 5000).foreach(
      _ => deepMap = Map("k" -> deepMap)
    )
    intercept[SQLException](ps.setObject(1, deepMap))
  }

  test("setObject keeps the key order of a Scala and a Java map with more than four keys") {
    val keys     = List("k6", "k5", "k4", "k3", "k2", "k1")
    val expected = keys
      .map(
        k => s""""$k":1"""
      )
      .mkString("{", ",", "}")
    assertEquals(renderParameter(scala.collection.mutable.LinkedHashMap.from(keys.map(_ -> 1))), expected)
    assertEquals(renderParameter(scala.collection.immutable.ListMap.from(keys.map(_ -> 1))), expected)
    val javaMap = new java.util.LinkedHashMap[String, Any]()
    keys.foreach(
      k => javaMap.put(k, 1)
    )
    assertEquals(renderParameter(javaMap), expected)
    assertEquals(renderParameter(List(javaMap)), s"[$expected]")
  }

  test("setObject rejects a Document nested deeper than 100 levels with a SQLException") {
    val ps        = newStatement("SELECT * FROM people WHERE name = ?")
    var deep: Any = Document("k" -> 1)
    (1 to 150).foreach(
      _ => deep = Map("k" -> deep)
    )
    intercept[SQLException](ps.setObject(1, deep))
  }

  test("setObject accepts the same Document twice in a list (no cycle)") {
    val shared = Document("k" -> 1)
    assertEquals(renderParameter(List(shared, shared)), """[{"k":1},{"k":1}]""")
  }

  private def equivalentRendering(document: Document, map: scala.collection.immutable.ListMap[String, Any]): Unit =
    assertEquals(renderParameter(document), renderParameter(map))

  test("setObject renders BSON numbers, null and Decimal128 special values of a Document like the equivalent Map") {
    equivalentRendering(
      Document(
        "n" -> new org.bson.BsonDecimal128(org.bson.types.Decimal128.NaN),
        "z" -> new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("-0.000"))
      ),
      scala.collection.immutable.ListMap("n" -> org.bson.types.Decimal128.NaN, "z" -> org.bson.types.Decimal128.parse("-0.000"))
    )
    equivalentRendering(
      Document("d"                           -> new org.bson.BsonDouble(Double.NaN), "n" -> new org.bson.BsonNull(), "l" -> new org.bson.BsonInt64(5L)),
      scala.collection.immutable.ListMap("d" -> Double.NaN, "n"                          -> null, "l"                    -> 5L)
    )
  }

  test("setObject renders a BsonBinary of a Document like the equivalent byte array in a Map") {
    equivalentRendering(Document("b" -> new org.bson.BsonBinary(Array[Byte](1, 2, 3))), scala.collection.immutable.ListMap("b" -> Array[Byte](1, 2, 3)))
    assertEquals(renderParameter(Document("b" -> new org.bson.BsonBinary(Array[Byte](1, 2, 3)))), """{"b":[1,2,3]}""")
  }

  test("setObject renders a key with a backslash like the equivalent Map") {
    equivalentRendering(Document("a\\b" -> 1), scala.collection.immutable.ListMap("a\\b" -> 1))
  }

  test("setObject rejects a key with a dollar sign or a dot in a Document and in a Map with a SQLException") {
    List("$x", "a.b").foreach {
      key =>
        intercept[SQLException](preparedStatement.setObject(1, Document(key -> 1)))
        intercept[SQLException](preparedStatement.setObject(1, scala.collection.immutable.ListMap(key -> 1)))
    }
  }

  test("setObject renders a Document in a Set like the equivalent Map in a Set") {
    assertEquals(renderParameter(Set(Document("k" -> 1))), renderParameter(Set(Map("k" -> 1))))
    assertEquals(renderParameter(Set(Document("k" -> 1))), """[{"k":1}]""")
  }

  test("setObject rejects a mutable Document that contains itself with a SQLException") {
    val self = org.mongodb.scala.bson.collection.mutable.Document("a" -> 1)
    self.toBsonDocument.put("self", self.toBsonDocument)
    intercept[SQLException](renderParameter(self))
  }

  private val documentParamCollection = "prepared_document_param"
  private val expectedData            = bsonOf("""{"a":1,"sub":{"b":"x"}}""")

  private def bsonOf(json: String): BsonValue = BsonDocument.parse("""{"v":""" + json + "}").get("v")

  // the stored documents as BSON (the order of the fields of the document itself is not part of the comparison, the order inside `data` is)
  private def storedBson(): List[BsonDocument] =
    provider.dao(documentParamCollection).find().resultList().map(_.toBsonDocument).toList

  private def assertStored(expected: BsonValue, clue: Any = ""): Unit = {
    val docs = storedBson()
    assertEquals(docs.size, 1, clue)
    assertEquals(docs.head.getString("name").getValue, "n1", clue)
    assertEquals(docs.head.get("data"), expected, clue)
    assertEquals(docs.head.get("data").toString, expected.toString, clue)
  }

  private def storedDocuments(): List[String] =
    provider
      .dao(documentParamCollection)
      .find()
      .resultList()
      .map(
        d => (d - "_id").toJson()
      )
      .toList

  private def cleanDocumentParam(): Unit = provider.dao(documentParamCollection).drop().result()

  private def seedDocumentParam(data: Document): Unit = {
    cleanDocumentParam()
    provider.dao(documentParamCollection).insertOne(Document("name" -> "n1", "data" -> data)).result()
  }

  private def documentParamValues: Seq[(String, Any)] =
    Seq("Map" -> Map("a" -> 1, "sub" -> Map("b" -> "x")), "Document" -> Document("a" -> 1, "sub" -> Document("b" -> "x")))

  private def storedData(): org.bson.BsonValue = provider.dao(documentParamCollection).find().resultList().head.get("data").get

  private def insertParam(value: Any): Unit = {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setObject(2, value)
    st.executeUpdate()
  }

  private def updateParam(value: Any): Unit = {
    seedDocumentParam(Document("old" -> 1))
    val st = connection.prepareStatement("UPDATE prepared_document_param SET data = ? WHERE name = 'n1'")
    st.setObject(1, value)
    st.executeUpdate()
  }

  private def deleteWhereParam(value: Any): Int = {
    val st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data = ?")
    st.setObject(1, value)
    st.executeUpdate()
  }

  private def seedParamValue(data: BsonValue): Unit = {
    cleanDocumentParam()
    provider.dao(documentParamCollection).insertOne(Document("name" -> "n1", "data" -> data)).result()
  }

  private def intArray(values: Int*): BsonArray = new BsonArray(
    values
      .map(
        i => new BsonInt32(i): BsonValue
      )
      .asJava
  )

  private def nestedMap(levels: Int): Map[String, Any] =
    (1 until levels).foldLeft(Map[String, Any]("k" -> 1))(
      (inner, _) => Map("k" -> inner)
    )

  test("INSERT with a Map and with a Document parameter stores an embedded document") {
    documentParamValues.foreach {
      case (label, value) =>
        insertParam(value)
        assertStored(expectedData, label)
        assert(storedData().asDocument().get("a").isInt32, label)
    }
  }

  test("INSERT with a Map parameter keeps the column order of 2, 5 and 20 columns") {
    val sets = List(
      List("name", "data"),
      List("z", "y", "x", "w", "v"),
      (19 to 0 by -1)
        .map(
          i => s"c$i"
        )
        .toList
    )
    sets.foreach {
      columns =>
        cleanDocumentParam()
        val st = connection.prepareStatement(s"INSERT INTO prepared_document_param (${columns.mkString(", ")}) VALUES (${columns
            .map(
              _ => "?"
            )
            .mkString(", ")})")
        columns.zipWithIndex.foreach {
          case (_, i) if i == columns.size - 1 => st.setObject(i + 1, Map("a" -> 1, "sub" -> Map("b" -> "x")))
          case (_, i)                          => st.setString(i + 1, s"v$i")
        }
        st.executeUpdate()
        val keys = provider.dao(documentParamCollection).find().resultList().head.toBsonDocument.keySet.asScala.toList.filterNot(_ == "_id")
        assertEquals(keys, columns)
    }
  }

  test("INSERT batch keeps the column order of 5 columns") {
    cleanDocumentParam()
    val columns = List("z", "y", "x", "w", "v")
    val st      = connection.prepareStatement(s"INSERT INTO prepared_document_param (${columns.mkString(", ")}) VALUES (?, ?, ?, ?, ?)")
    (1 to 2).foreach {
      r =>
        columns.indices.foreach(
          i => st.setString(i + 1, s"v$r$i")
        )
        st.addBatch()
    }
    assertEquals(st.executeBatch().toList, List(1, 1))
    val keys = provider.dao(documentParamCollection).find().resultList().map(_.toBsonDocument.keySet.asScala.toList.filterNot(_ == "_id"))
    assertEquals(keys.toList, List(columns, columns))
  }

  test("INSERT with a nested column and placeholders stores an embedded document") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (address.city, name) VALUES (?, ?)")
    st.setString(1, "x")
    st.setString(2, "n")
    assertEquals(st.executeUpdate(), 1)
    val doc = provider.dao(documentParamCollection).find().resultList().head.toBsonDocument
    assertEquals(doc.keySet.asScala.toList, List("_id", "address", "name"))
    assertEquals(doc.getDocument("address").getString("city").getValue, "x")
  }

  test("INSERT batch with a nested column stores an embedded document per row") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (address.city, name) VALUES (?, ?)")
    List("x", "y").foreach {
      city =>
        st.setString(1, city)
        st.setString(2, "n")
        st.addBatch()
    }
    assertEquals(st.executeBatch().toList, List(1, 1))
    val docs = provider.dao(documentParamCollection).find().resultList().map(_.toBsonDocument).toList
    assertEquals(docs.map(_.getDocument("address").getString("city").getValue).sorted, List("x", "y"))
    docs.foreach(
      d => assertEquals(d.keySet.asScala.toList, List("_id", "address", "name"))
    )
  }

  test("INSERT with a Map and with a Document parameter at a nested column stores an embedded document") {
    List[(String, Any)]("Map" -> Map("lat" -> 1, "sub" -> Map("b" -> "x")), "Document" -> Document("lat" -> 1, "sub" -> Document("b" -> "x"))).foreach {
      case (label, value) =>
        cleanDocumentParam()
        val st = connection.prepareStatement("INSERT INTO prepared_document_param (address.geo, name) VALUES (?, ?)")
        st.setObject(1, value)
        st.setString(2, "n")
        assertEquals(st.executeUpdate(), 1, label)
        val doc = provider.dao(documentParamCollection).find().resultList().head.toBsonDocument
        assertEquals(doc.keySet.asScala.toList, List("_id", "address", "name"), label)
        assertEquals(doc.getDocument("address").keySet.asScala.toList, List("geo"), label)
        val geo = doc.getDocument("address").getDocument("geo")
        assertEquals(geo.keySet.asScala.toList, List("lat", "sub"), label)
        assert(geo.get("lat").isInt32, label)
        assertEquals(geo.getDocument("sub").getString("b").getValue, "x", label)
        assertEquals(doc.getString("name").getValue, "n", label)
    }
  }

  test("INSERT with a Map parameter at address and a column address.city is rejected as overlapping") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (address, address.city) VALUES (?, ?)")
    st.setObject(1, Map("city" -> "x"))
    st.setString(2, "y")
    val error = intercept[SQLException](st.executeUpdate())
    assert(error.getMessage.contains("overlapping"), error.getMessage)
    assertEquals(provider.dao(documentParamCollection).count().result(), 0L)
  }

  test("UPDATE SET with a Map and with a Document parameter replaces the field with an embedded document") {
    documentParamValues.foreach {
      case (label, value) =>
        updateParam(value)
        assertStored(expectedData, label)
    }
  }

  test("WHERE data = ? with a Map and with a Document parameter matches the embedded document") {
    documentParamValues.foreach {
      case (label, value) =>
        seedDocumentParam(Document("a" -> 1, "sub" -> Document("b" -> "x")))
        assertEquals(deleteWhereParam(value), 1, label)
        assertEquals(storedDocuments(), Nil, label)
    }
  }

  test("WHERE data = ? compares the embedded document exactly: the key order and the values count") {
    seedDocumentParam(Document("a" -> 1, "sub" -> Document("b" -> "x")))
    // MongoDB compares an embedded document by value including the order of its fields
    val reordered = scala.collection.immutable.ListMap[String, Any]("sub" -> Map("b" -> "x"), "a" -> 1)
    assertEquals(deleteWhereParam(reordered), 0)
    assertEquals(deleteWhereParam(Map("a" -> 1)), 0)
    assertEquals(deleteWhereParam(Map("a" -> 2, "sub" -> Map("b" -> "x"))), 0)
    assertStored(expectedData)
  }

  test("INSERT and UPDATE SET with a List parameter store an array of Int32") {
    insertParam(List(1, 2, 3))
    assertEquals(storedData(), intArray(1, 2, 3))
    assert(storedData().asArray().get(0).isInt32)
    updateParam(List(1, 2, 3))
    assertEquals(storedData(), intArray(1, 2, 3))
    insertParam(java.util.Arrays.asList(1, 2, 3))
    assertEquals(storedData(), intArray(1, 2, 3))
    insertParam(Array(1, 2, 3))
    assertEquals(storedData(), intArray(1, 2, 3))
  }

  test("WHERE data = ? with a List parameter matches the stored array exactly") {
    seedParamValue(intArray(1, 2, 3))
    assertEquals(deleteWhereParam(List(3, 2, 1)), 0)
    assertEquals(deleteWhereParam(List(1, 2)), 0)
    assertEquals(deleteWhereParam(List(1, 2, 3)), 1)
    assertEquals(storedDocuments(), Nil)
  }

  test("nested lists, a list in a Map and a Map in a List are stored with their structure") {
    insertParam(List(List(1, 2), List(3)))
    assertStored(bsonOf("[[1,2],[3]]"))
    insertParam(Map("l" -> List(1, 2), "m" -> Map("n" -> List("x"))))
    assertStored(bsonOf("""{"l":[1,2],"m":{"n":["x"]}}"""))
    insertParam(List(Map("a" -> 1), Document("b" -> "x")))
    assertStored(bsonOf("""[{"a":1},{"b":"x"}]"""))
    updateParam(Map("l" -> List(Map("a" -> 1))))
    assertStored(bsonOf("""{"l":[{"a":1}]}"""))
    seedParamValue(new BsonDocument("l", new BsonArray(java.util.Arrays.asList(new BsonDocument("a", new BsonInt32(1))))))
    assertEquals(deleteWhereParam(Map("l" -> List(Map("a" -> 1)))), 1)
  }

  test("an empty Map, an empty Document and an empty List are stored as an empty document and an empty array") {
    insertParam(Map.empty[String, Any])
    assertStored(bsonOf("{}"))
    insertParam(Document())
    assertStored(bsonOf("{}"))
    insertParam(List.empty[Int])
    assertStored(bsonOf("[]"))
    seedParamValue(new BsonArray())
    assertEquals(deleteWhereParam(List.empty[Int]), 1)
  }

  test("a null in a List and in a Map is stored as BSON null") {
    insertParam(List(1, null, 3))
    assert(storedData().asArray().get(1).isNull)
    insertParam(Map("a" -> null))
    assert(storedData().asDocument().get("a").isNull)
  }

  test("ObjectId and dates inside a Map parameter are stored as strings") {
    val id = new ObjectId()
    insertParam(Map("id" -> id, "d" -> new java.util.Date(0L)))
    val data = storedData().asDocument()
    assertEquals(data.getString("id").getValue, id.toHexString)
    assert(data.get("d").isString, data.toString)
  }

  test("a single quote and an operator-like text in a value are stored as plain text") {
    insertParam(Map("a" -> "it's", "b" -> "x' OR '1'='1", "c" -> "$where", "d" -> "}, {"))
    val data = storedData().asDocument()
    assertEquals(data.getString("a").getValue, "it's")
    assertEquals(data.getString("b").getValue, "x' OR '1'='1")
    assertEquals(data.getString("c").getValue, "$where")
    assertEquals(data.getString("d").getValue, "}, {")
    assertEquals(provider.dao(documentParamCollection).find().resultList().size, 1)
    seedParamValue(data)
    assertEquals(deleteWhereParam(Map("a" -> "it's", "b" -> "x' OR '1'='1", "c" -> "$where", "d" -> "}, {")), 1)
  }

  test("a Map nested 50 levels deep is stored, 101 levels are rejected with a SQLException") {
    insertParam(nestedMap(50))
    var node  = storedData().asDocument()
    var depth = 1
    while (node.containsKey("k") && node.get("k").isDocument) {
      node = node.getDocument("k")
      depth += 1
    }
    assertEquals(depth, 50)
    intercept[SQLException](insertParam(nestedMap(101)))
    intercept[SQLException](updateParam(nestedMap(101)))
    intercept[SQLException](deleteWhereParam(nestedMap(101)))
  }

  private def dollarKeyValues: Seq[(String, Any)] =
    Seq(
      "top-level Map"      -> Map("$where" -> "1"),
      "top-level Document" -> Document("$expr" -> 1),
      "nested Map"         -> Map("a" -> Map("$gt" -> 1)),
      "nested Document"    -> Document("a" -> Document("$gt" -> 1)),
      "list in Map"        -> Map("a" -> List(Map("$x" -> 1))),
      "Map in List"        -> List(Map("$x" -> 1)),
      "second key"         -> scala.collection.immutable.ListMap[String, Any]("a" -> 1, "$oid" -> "x")
    )

  test("a key that starts with a dollar sign is rejected with a SQLException in INSERT") {
    dollarKeyValues.foreach {
      case (label, value) =>
        cleanDocumentParam()
        intercept[SQLException](insertParam(value))
        assertEquals(provider.dao(documentParamCollection).find().resultList().size, 0, label)
    }
  }

  test("a key that starts with a dollar sign is rejected with a SQLException in UPDATE SET and leaves the document unchanged") {
    dollarKeyValues.foreach {
      case (label, value) =>
        intercept[SQLException](updateParam(value))
        assertStored(bsonOf("""{"old":1}"""), label)
    }
  }

  test("a key that starts with a dollar sign is rejected with a SQLException in WHERE and deletes nothing") {
    dollarKeyValues.foreach {
      case (label, value) =>
        seedDocumentParam(Document("a" -> 1))
        intercept[SQLException](deleteWhereParam(value))
        assertEquals(storedDocuments().size, 1, label)
    }
  }

  // decided: dot-keys are rejected everywhere. MongoDB 4.4 refuses them on insert, 5.0+ stores them, so only a uniform rejection behaves the same on every tested server version.
  private def dotKeyValues: Seq[(String, Any)] =
    Seq(
      "top-level Map"      -> Map("a.b" -> 1),
      "top-level Document" -> Document("a.b" -> 1),
      "nested"             -> Map("x" -> Map("a.b" -> 1)),
      "in List"            -> List(Map("a.b" -> 1))
    )

  test("a key with a dot is rejected with a SQLException in INSERT, UPDATE SET and WHERE") {
    dotKeyValues.foreach {
      case (label, value) =>
        intercept[SQLException](insertParam(value))
        intercept[SQLException](updateParam(value))
        seedDocumentParam(Document("a" -> 1))
        intercept[SQLException](deleteWhereParam(value))
        assertEquals(storedDocuments().size, 1, label)
    }
  }

  test("a later setString replaces a Map parameter of the same index") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setObject(2, Map("a" -> 1))
    st.setString(2, "text")
    st.executeUpdate()
    assertEquals(storedData(), new org.bson.BsonString("text"))
  }

  test("addBatch keeps the document and array parameters of every entry") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setObject(2, Map("a" -> 1))
    st.addBatch()
    st.setString(1, "n2")
    st.setObject(2, List(1, 2))
    st.addBatch()
    st.executeBatch()
    val docs = storedBson()
      .map(
        d => d.getString("name").getValue -> d.get("data")
      )
      .sortBy(_._1)
    assertEquals(docs, List("n1" -> bsonOf("""{"a":1}"""), "n2" -> bsonOf("[1,2]")))
  }

  test("a double quote and a backslash in a value or a key are stored and found unchanged") {
    val values: Seq[Any] = Seq(
      Map("q"      -> "say \"hi\"", "b" -> "a\\", "k\"" -> 1, "e" -> "a\\\"b"),
      Document("q" -> "say \"hi\""),
      List("a\"] OR 1=1 --", "c\\", "it's"),
      List(Document("a" -> Document("b" -> "say \"hi\"")))
    )
    values.foreach {
      value =>
        insertParam(value)
        val stored = storedData()
        assertEquals(deleteWhereParam(value), 1, value.toString)
        seedParamValue(stored)
        assertEquals(deleteWhereParam(value), 1, value.toString)
    }
  }

  test("a key that starts with a dollar sign or contains a dot is rejected inside Option, Either and a case class too") {
    val values: Seq[Any] = Seq(
      Map("a" -> Some(Map("$gt" -> 1))),
      List(Some(Map("$x" -> 1))),
      Map("a" -> Some(Map("a.b" -> 1))),
      List(ParamHolder(Map("$where" -> "x"))),
      Map("a" -> ParamHolder(Map("a.b" -> 1))),
      Map("a" -> Right(Map("$x" -> 1)))
    )
    values.foreach {
      value =>
        intercept[SQLException](preparedStatement.setObject(1, value))
        intercept[SQLException](insertParam(value))
    }
  }

  test("a document or array parameter as an element of an array literal is rejected") {
    seedDocumentParam(Document("old" -> 1))
    val st = connection.prepareStatement("UPDATE prepared_document_param SET data = [?, 2] WHERE name = 'n1'")
    st.setObject(1, Map("a" -> 1))
    intercept[SQLException](st.executeUpdate())
    assertStored(bsonOf("""{"old":1}"""))
  }

  test("characterization: an array literal without a parameter is still stored as its text") {
    cleanDocumentParam()
    connection.createStatement().executeUpdate("INSERT INTO prepared_document_param (name, data) VALUES ('n1', [1, 2])")
    assert(storedData().isString, storedData().toString)
  }

  test("a document or array parameter on the left side of a comparison, in LIMIT and in OFFSET is rejected") {
    seedDocumentParam(Document("a" -> 1))
    Seq[Any](Map("a" -> 1), List(1, 2)).foreach {
      value =>
        val left = connection.prepareStatement("DELETE FROM prepared_document_param WHERE ? = data")
        left.setObject(1, value)
        intercept[SQLException](left.executeUpdate())
        val limit = connection.prepareStatement("SELECT * FROM prepared_document_param LIMIT ?")
        limit.setObject(1, value)
        intercept[SQLException](limit.executeQuery())
        val offset = connection.prepareStatement("SELECT * FROM prepared_document_param LIMIT 5 OFFSET ?")
        offset.setObject(1, value)
        intercept[SQLException](offset.executeQuery())
    }
    assertEquals(storedDocuments().size, 1)
  }

  test("a Number subclass without a dedicated rendering is quoted, its toString never reaches the SQL text") {
    seedDocumentParam(Document("a" -> 1))
    val st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE name = ?").asInstanceOf[MongoPreparedStatement]
    st.setObject(1, new SqlLikeNumber)
    assertEquals(stored(st).getString(1), "1) OR (1=1")
    assertEquals(st.executeUpdate(), 0)
    assertEquals(storedDocuments().size, 1)
    st.setObject(1, BigDecimal("1.5"))
    assertEquals(stored(st).getString(1), "1.5")
    st.setObject(1, new java.util.concurrent.atomic.AtomicLong(7L))
    assertEquals(stored(st).getString(1), "7")
  }

  test("SELECT with WHERE data = ? finds a Map and a List") {
    documentParamValues.foreach {
      case (label, value) =>
        seedDocumentParam(Document("a" -> 1, "sub" -> Document("b" -> "x")))
        val st = connection.prepareStatement("SELECT * FROM prepared_document_param WHERE data = ?")
        st.setObject(1, value)
        val rs = st.executeQuery()
        assert(rs.next(), label)
        assertEquals(rs.getString("name"), "n1", label)
    }
    seedParamValue(intArray(1, 2, 3))
    val st = connection.prepareStatement("SELECT * FROM prepared_document_param WHERE data = ?")
    st.setObject(1, List(1, 2, 3))
    val rs = st.executeQuery()
    assert(rs.next())
    st.setObject(1, List(3, 2, 1))
    assert(!st.executeQuery().next())
  }

  test("the same PreparedStatement runs twice with different Map values") {
    cleanDocumentParam()
    provider.dao(documentParamCollection).insertOne(Document("name" -> "n1", "data" -> Document("a" -> 1))).result()
    provider.dao(documentParamCollection).insertOne(Document("name" -> "n2", "data" -> Document("a" -> 2))).result()
    val st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data = ?")
    st.setObject(1, Map("a" -> 1))
    assertEquals(st.executeUpdate(), 1)
    st.setObject(1, Map("a" -> 2))
    assertEquals(st.executeUpdate(), 1)
    assertEquals(storedDocuments(), Nil)
  }

  test("UPDATE SET data = ? WHERE data = ? with two document parameters") {
    seedDocumentParam(Document("a" -> 1))
    val st = connection.prepareStatement("UPDATE prepared_document_param SET data = ? WHERE data = ?")
    st.setObject(1, Map("b" -> 2))
    st.setObject(2, Map("a" -> 1))
    assertEquals(st.executeUpdate(), 1)
    assertStored(bsonOf("""{"b":2}"""))
  }

  test("a multi-row INSERT with document and array parameters stores every row") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?), (?, ?)")
    st.setString(1, "n1")
    st.setObject(2, Map("a" -> 1))
    st.setString(3, "n2")
    st.setObject(4, List(1, 2))
    st.executeUpdate()
    val rows = storedBson()
      .map(
        d => d.getString("name").getValue -> d.get("data")
      )
      .sortBy(_._1)
    assertEquals(rows, List("n1" -> bsonOf("""{"a":1}"""), "n2" -> bsonOf("[1,2]")))
  }

  test("setNull and setObject(null) replace a Map parameter, clearParameters removes it, getString returns the JSON text") {
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)").asInstanceOf[MongoPreparedStatement]
    st.setString(1, "n1")
    st.setObject(2, Map("a" -> 1))
    assertEquals(stored(st).getString(2), """{"a":1}""")
    st.setNull(2, java.sql.Types.NULL)
    cleanDocumentParam()
    st.executeUpdate()
    assert(storedData().isNull)
    st.setObject(2, Map("a" -> 1))
    st.setObject(2, null)
    cleanDocumentParam()
    st.executeUpdate()
    assert(storedData().isNull)
    st.setObject(2, Map("a" -> 1))
    st.clearParameters()
    st.setString(1, "n1")
    intercept[SQLException](st.executeUpdate())
  }

  test("a mixed batch keeps the document parameters of its entries") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setObject(2, Map("a" -> 1))
    st.addBatch()
    st.setString(1, "n2")
    st.setString(2, "text")
    st.addBatch()
    st.addBatch("INSERT INTO prepared_document_param (name, data) VALUES ('n3', 3)")
    st.executeBatch()
    val rows = storedBson()
      .map(
        d => d.getString("name").getValue -> d.get("data")
      )
      .sortBy(_._1)
    assertEquals(rows, List("n1" -> bsonOf("""{"a":1}"""), "n2" -> bsonOf(""""text""""), "n3" -> new org.bson.BsonInt64(3L)))
  }

  test("a named placeholder in a plain Statement or a SQL text is rejected") {
    seedDocumentParam(Document("old" -> 1))
    List(":foo", ":mongocamp_p1").foreach {
      name =>
        val sql = s"UPDATE prepared_document_param SET data = $name WHERE name = 'n1'"
        intercept[SQLException](connection.createStatement().executeUpdate(sql))
        intercept[SQLException](preparedStatement.executeUpdate(sql))
    }
    assertStored(bsonOf("""{"old":1}"""))
  }

  test("execute() with a document parameter") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setObject(2, Map("a" -> 1, "sub" -> Map("b" -> "x")))
    st.execute()
    assertStored(expectedData)
  }

  test("a document or array parameter on the left side of IS NULL, IN and BETWEEN is rejected and deletes nothing") {
    seedDocumentParam(Document("a" -> 1))
    List(
      "DELETE FROM prepared_document_param WHERE ? IS NULL",
      "DELETE FROM prepared_document_param WHERE ? IS NOT NULL",
      "DELETE FROM prepared_document_param WHERE ? IN ('a')",
      "DELETE FROM prepared_document_param WHERE ? BETWEEN 1 AND 2"
    ).foreach {
      sql =>
        val st = connection.prepareStatement(sql)
        st.setObject(1, Map("a" -> 1))
        intercept[SQLException](st.executeUpdate())
        assertEquals(storedDocuments().size, 1, sql)
    }
  }

  test("a bound scalar parameter on the left side of a comparison is rejected and deletes nothing") {
    seedDocumentParam(Document("a" -> 1))
    val st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE ? IS NULL OR a = ?")
    st.setString(1, "x")
    st.setInt(2, 2)
    intercept[SQLException](st.executeUpdate())
    assertEquals(storedDocuments().size, 1)
  }

  test("a text in the select list that looks like a placeholder is no document parameter") {
    seedDocumentParam(Document("a" -> 1))
    val st = connection.prepareStatement("SELECT 'x :mongocamp_p1' AS t FROM prepared_document_param WHERE data = ?")
    st.setObject(1, Map("a" -> 1))
    val rs = st.executeQuery()
    assert(rs.next())
    assertEquals(rs.getString("t"), "x :mongocamp_p1")
    assert(!rs.next())
  }

  test("a document or array parameter in the select list, GROUP BY and ORDER BY is rejected") {
    seedDocumentParam(Document("a" -> 1))
    List("SELECT ? FROM prepared_document_param", "SELECT * FROM prepared_document_param ORDER BY ?", "SELECT name FROM prepared_document_param GROUP BY ?")
      .foreach {
        sql =>
          val st = connection.prepareStatement(sql)
          st.setObject(1, Map("a" -> 1))
          intercept[SQLException](st.executeQuery())
      }
  }

  test("a nested array literal with a document or array parameter is rejected") {
    seedDocumentParam(Document("old" -> 1))
    val st = connection.prepareStatement("UPDATE prepared_document_param SET data = [[?], 2] WHERE name = 'n1'")
    st.setObject(1, List(1))
    intercept[SQLException](st.executeUpdate())
    assertStored(bsonOf("""{"old":1}"""))
  }

  test("a Decimal128 is stored as a number and found in a numeric field, other Number types are quoted") {
    insertParam(org.bson.types.Decimal128.parse("1.50"))
    assert(storedData().isNumber, storedData().toString)
    seedParamValue(new org.bson.BsonDouble(1.5))
    assertEquals(deleteWhereParam(org.bson.types.Decimal128.parse("1.50")), 1)
    val adder = new java.util.concurrent.atomic.LongAdder()
    adder.add(5L)
    insertParam(adder)
    assert(storedData().isString, storedData().toString)
  }

  // BEHAVIOUR CHANGE (review 4.0.0): NaN and the infinities used to be stored as the strings "NaN"/"Infinity" (characterization test), they are real BSON doubles now.
  test("NaN and the infinities as a top-level parameter are stored as BSON doubles, nested they are null") {
    insertParam(Double.NaN)
    assertEquals(storedData().getBsonType, org.bson.BsonType.DOUBLE)
    assert(storedData().asDouble().getValue.isNaN, storedData().toString)
    insertParam(Double.NegativeInfinity)
    assertEquals(storedData(), new org.bson.BsonDouble(Double.NegativeInfinity))
    insertParam(List(1.0, Double.NaN, Double.NegativeInfinity))
    val values = storedData().asArray()
    assert(values.get(1).isNull && values.get(2).isNull, values.toString)
  }

  test("a rejected setObject does not leave the value of the earlier call bound") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setObject(2, Map("a" -> 1))
    intercept[SQLException](st.setObject(2, Map("$x" -> 1)))
    intercept[SQLException](st.executeUpdate())
    assertEquals(storedDocuments(), Nil)
  }

  test("IN (?) with a List compares the whole array, it does not expand the list") {
    seedParamValue(intArray(1, 2))
    var st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data IN (?)")
    st.setObject(1, List(1, 2))
    assertEquals(st.executeUpdate(), 1)
    seedParamValue(new BsonInt32(1))
    st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data IN (?)")
    st.setObject(1, List(1, 2))
    assertEquals(st.executeUpdate(), 0)
  }

  // ---- signed number literals (separate from the parameter feature: the sign of a SQL number literal) ----

  test("a negative number parameter keeps its sign in INSERT") {
    val values: Seq[(String, java.sql.PreparedStatement => Unit, Double)] =
      Seq(("int", _.setInt(2, -5), -5.0), ("double", _.setDouble(2, -1.5), -1.5), ("bigDecimal", _.setBigDecimal(2, new java.math.BigDecimal("-2.5")), -2.5))
    values.foreach {
      case (label, bind, expected) =>
        cleanDocumentParam()
        val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
        st.setString(1, "n1")
        bind(st)
        st.executeUpdate()
        assertEquals(storedData().asNumber().doubleValue(), expected, label)
    }
  }

  test("a negative number literal keeps its sign in INSERT, UPDATE and WHERE") {
    seedParamValue(new BsonInt32(-1))
    assertEquals(connection.createStatement().executeUpdate("DELETE FROM prepared_document_param WHERE data = -1"), 1)
    seedParamValue(new BsonInt32(1))
    assertEquals(connection.createStatement().executeUpdate("DELETE FROM prepared_document_param WHERE data = -1"), 0)
    connection.createStatement().executeUpdate("UPDATE prepared_document_param SET data = -7 WHERE name = 'n1'")
    assertEquals(storedData().asNumber().intValue(), -7)
  }

  test("WHERE with a concatenation of literals deletes the matching document, a column is an SQLException") {
    val statement = connection.createStatement()
    statement.executeUpdate("DELETE FROM jdbc_where_concat")
    statement.executeUpdate("INSERT INTO jdbc_where_concat (name) VALUES ('ab')")
    statement.executeUpdate("INSERT INTO jdbc_where_concat (name) VALUES ('c')")
    assertEquals(statement.executeUpdate("DELETE FROM jdbc_where_concat WHERE name = 'a' || 'b'"), 1)
    statement.executeUpdate("INSERT INTO jdbc_where_concat (name) VALUES ('ab')")
    assertEquals(statement.executeUpdate("DELETE FROM jdbc_where_concat WHERE name = CONCAT('a', 'b')"), 1)
    statement.executeUpdate("INSERT INTO jdbc_where_concat (name) VALUES ('ab')")
    val prepared = connection.prepareStatement("DELETE FROM jdbc_where_concat WHERE name = ? || 'b'")
    prepared.setString(1, "a")
    assertEquals(prepared.executeUpdate(), 1)
    prepared.setNull(1, java.sql.Types.VARCHAR)
    val nullError = intercept[SQLException](prepared.executeUpdate())
    assert(nullError.getMessage.contains("evaluates to NULL"), nullError.getMessage)
    val error = intercept[SQLException](statement.executeUpdate("DELETE FROM jdbc_where_concat WHERE name = 'a' || name"))
    assert(error.getMessage.contains("only supported for literals"), error.getMessage)
  }

  test("a prepared DELETE resolves the table qualifier in WHERE") {
    preparedStatement.executeUpdate("INSERT INTO table_name (column1, column2) VALUES ('qualifier', 987654);")
    val del = newStatement("DELETE FROM table_name WHERE table_name.column2 = ?")
    del.setInt(1, 987654)
    assertEquals(del.executeUpdate(), 1)
  }

  // ---- review 4.0.0 fixes ----

  private val reviewCollection = "review_fixes_jdbc"

  private def seedReview(docs: Document*): Unit = {
    provider.dao(reviewCollection).drop().result()
    if (docs.nonEmpty) provider.dao(reviewCollection).insertMany(docs.toList).result()
  }

  private def reviewNames(rs: java.sql.ResultSet): List[String] = {
    val b = List.newBuilder[String]
    while (rs.next()) b += rs.getString("name")
    b.result().sorted
  }

  private def seedSigned(): Unit =
    seedReview(
      Document("name" -> "p5x", "n" -> 5, "m"  -> "x"),
      Document("name" -> "p5y", "n" -> 5, "m"  -> "y"),
      Document("name" -> "m5", "n"  -> -5, "m" -> "x"),
      Document("name" -> "p7", "n"  -> 7, "m"  -> "x")
    )

  test("= -? with a negative number parameter matches like the literal = 5") {
    seedSigned()
    val expected                                                 = List("p5x", "p5y")
    val binds: Seq[(String, java.sql.PreparedStatement => Unit)] = Seq(
      "int"        -> (_.setInt(1, -5)),
      "long"       -> (_.setLong(1, -5L)),
      "double"     -> (_.setDouble(1, -5.0)),
      "bigDecimal" -> (_.setBigDecimal(1, new java.math.BigDecimal("-5"))),
      "object"     -> (_.setObject(1, BigDecimal("-5")))
    )
    binds.foreach {
      case (label, bind) =>
        val st = connection.prepareStatement(s"SELECT name FROM $reviewCollection WHERE n = -?")
        bind(st)
        assertEquals(reviewNames(st.executeQuery()), expected, label)
    }
  }

  test("= -? followed by another condition on the same line still applies it") {
    seedSigned()
    val st = connection.prepareStatement(s"SELECT name FROM $reviewCollection WHERE n = -? AND m = ?")
    st.setInt(1, -5)
    st.setString(2, "y")
    assertEquals(reviewNames(st.executeQuery()), List("p5y"))
  }

  test("INSERT with -? and a negative parameter stores the positive value") {
    seedReview()
    val st = connection.prepareStatement(s"INSERT INTO $reviewCollection (name, n) VALUES (?, -?)")
    st.setString(1, "neg")
    st.setInt(2, -5)
    st.executeUpdate()
    val doc = provider.dao(reviewCollection).find().resultList().head
    assertEquals(doc.get("n").get.asNumber().intValue(), 5)
  }

  test("NaN and the infinities are stored as BSON doubles by INSERT and found in WHERE") {
    val cases: Seq[(String, java.sql.PreparedStatement => Unit, Double)] = Seq(
      ("nan", _.setDouble(2, Double.NaN), Double.NaN),
      ("inf", _.setDouble(2, Double.PositiveInfinity), Double.PositiveInfinity),
      ("-inf", _.setDouble(2, Double.NegativeInfinity), Double.NegativeInfinity),
      ("float -inf", _.setFloat(2, Float.NegativeInfinity), Double.NegativeInfinity),
      ("object nan", _.setObject(2, java.lang.Double.valueOf(Double.NaN)), Double.NaN)
    )
    cases.foreach {
      case (label, bind, expected) =>
        cleanDocumentParam()
        val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
        st.setString(1, "n1")
        bind(st)
        st.executeUpdate()
        assertEquals(storedData().getBsonType, org.bson.BsonType.DOUBLE, label)
        assertEquals(java.lang.Double.compare(storedData().asDouble().getValue, expected), 0, label)
    }
    List(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity).foreach {
      v =>
        seedParamValue(new org.bson.BsonDouble(v))
        val st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data = ?")
        st.setDouble(1, v)
        assertEquals(st.executeUpdate(), 1, v.toString)
    }
  }

  test("setBigDecimal stores and compares exactly like setObject(BigDecimal)") {
    val big       = "9007199254740993"
    val viaObject = {
      cleanDocumentParam()
      val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
      st.setString(1, "n1")
      st.setObject(2, new java.math.BigDecimal(big))
      st.executeUpdate()
      storedData()
    }
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setBigDecimal(2, new java.math.BigDecimal(big))
    st.executeUpdate()
    assertEquals(storedData(), viaObject)
    assertEquals(storedData().asDecimal128().getValue.bigDecimalValue(), new java.math.BigDecimal(big))
    val del = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data = ?")
    del.setBigDecimal(1, new java.math.BigDecimal(big))
    assertEquals(del.executeUpdate(), 1)
  }

  private def insertViaStatement(bind: (java.sql.PreparedStatement, Int) => Unit): Unit = {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    bind(st, 2)
    st.executeUpdate()
  }

  test("BigDecimal and BigInteger parameters are stored as Decimal128") {
    insertViaStatement(
      (st, i) => st.setBigDecimal(i, new java.math.BigDecimal("1.50"))
    )
    assertEquals(storedData(), new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("1.50")))
    insertViaStatement(
      (st, i) => st.setObject(i, new java.math.BigDecimal("12345678901234567890.5"))
    )
    assertEquals(storedData(), new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("12345678901234567890.5")))
    insertViaStatement(
      (st, i) => st.setObject(i, new java.math.BigInteger("123456789012345678901234567890"))
    )
    assertEquals(storedData(), new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("123456789012345678901234567890")))
    insertViaStatement(
      (st, i) => st.setObject(i, BigDecimal("-2.5"))
    )
    assertEquals(storedData(), new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("-2.5")))
  }

  test("a BigDecimal that does not fit Decimal128 is an SQLException") {
    val tooLong = new java.math.BigDecimal("1." + "1" * 40)
    intercept[SQLException](
      insertViaStatement(
        (st, i) => st.setBigDecimal(i, tooLong)
      )
    )
  }

  test("ObjectId parameter matches _id") {
    val collection = "prepared_objectid_param"
    val oid        = new ObjectId()
    provider.dao(collection).drop().result()
    try {
      provider.dao(collection).insertOne(Document("_id" -> oid, "name" -> "n1")).result()
      val st = connection.prepareStatement(s"SELECT * FROM $collection WHERE _id = ?")
      st.setObject(1, oid)
      val rs = st.executeQuery()
      assert(rs.next())
      assertEquals(rs.getString("name"), "n1")
      assert(!rs.next())
    }
    finally provider.dao(collection).drop().result()
  }

  test("setObject with an ObjectId stores a BsonObjectId") {
    val oid = new ObjectId()
    insertViaStatement(
      (st, i) => st.setObject(i, oid)
    )
    assertEquals(storedData(), new org.bson.BsonObjectId(oid))
  }

  test("a Decimal128 parameter is found in a Decimal128 and in a double field") {
    seedParamValue(new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("1.50")))
    assertEquals(deleteWhereParam(new java.math.BigDecimal("1.5")), 1)
    seedParamValue(new org.bson.BsonDouble(1.5))
    assertEquals(deleteWhereParam(new java.math.BigDecimal("1.50")), 1)
    seedParamValue(new BsonInt32(5))
    assertEquals(deleteWhereParam(new java.math.BigDecimal("5")), 1)
  }

  test("a sign in front of a double or decimal parameter negates the BSON value, in front of a document it is rejected") {
    seedParamValue(new org.bson.BsonDouble(Double.NegativeInfinity))
    var st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data = -?")
    st.setDouble(1, Double.PositiveInfinity)
    assertEquals(st.executeUpdate(), 1)
    insertViaStatement(
      (st, i) => st.setDouble(i, Double.NegativeInfinity)
    )
    assertEquals(storedData(), new org.bson.BsonDouble(Double.NegativeInfinity))
    cleanDocumentParam()
    st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, -?)")
    st.setString(1, "n1")
    st.setDouble(2, Double.NegativeInfinity)
    st.executeUpdate()
    assertEquals(storedData(), new org.bson.BsonDouble(Double.PositiveInfinity))
    cleanDocumentParam()
    st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, -?)")
    st.setString(1, "n1")
    st.setBigDecimal(2, new java.math.BigDecimal("-2.5"))
    st.executeUpdate()
    assertEquals(storedData(), new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("2.5")))
    st = connection.prepareStatement("DELETE FROM prepared_document_param WHERE data = -?")
    st.setObject(1, Map("a" -> 1))
    intercept[SQLException](st.executeUpdate())
  }

  test("a NaN, Infinity or decimal parameter in the select list is a scalar value") {
    seedReview(Document("name" -> "abc"))
    val st = connection.prepareStatement(s"SELECT ? AS x FROM $reviewCollection")
    st.setDouble(1, Double.PositiveInfinity)
    val rs = st.executeQuery()
    assert(rs.next())
    assertEquals(rs.getDouble("x"), Double.PositiveInfinity)
  }

  test("setBigDecimal with null behaves like setNull") {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setBigDecimal(2, null)
    st.executeUpdate()
    assert(storedData().isNull, storedData().toString)
  }

  test("executing with an unset parameter throws an SQLException naming the index") {
    seedSigned()
    val st = connection.prepareStatement(s"SELECT name FROM $reviewCollection WHERE n = ? AND m = ?")
    st.setInt(1, 5)
    val error = intercept[SQLException](st.executeQuery())
    assert(error.getMessage.contains("parameter 2"), error.getMessage)
    val upd      = connection.prepareStatement(s"DELETE FROM $reviewCollection WHERE n = ?")
    val updError = intercept[SQLException](upd.executeUpdate())
    assert(updError.getMessage.contains("parameter 1"), updError.getMessage)
  }

  test("a bound parameter with a 20000 character text in a computed expression does not overflow the stack") {
    seedReview(Document("name" -> "abc"))
    val long = "x" * 20000
    val st   = connection.prepareStatement(s"SELECT CONCAT(name, ?) AS x FROM $reviewCollection")
    st.setString(1, long)
    val rs = st.executeQuery()
    assert(rs.next())
    assertEquals(rs.getString("x"), "abc" + long)
  }

  test("negative bound numbers work in IN lists, function arguments and UPDATE SET") {
    seedSigned()
    var st = connection.prepareStatement(s"SELECT name FROM $reviewCollection WHERE n IN (?, ?)")
    st.setInt(1, -5)
    st.setInt(2, 7)
    assertEquals(reviewNames(st.executeQuery()), List("m5", "p7"))
    st = connection.prepareStatement(s"SELECT name FROM $reviewCollection WHERE n IN (?)")
    st.setInt(1, -5)
    assertEquals(reviewNames(st.executeQuery()), List("m5"))
    st = connection.prepareStatement(s"SELECT ABS(?) AS a FROM $reviewCollection WHERE name = 'p7'")
    st.setInt(1, -5)
    val rs = st.executeQuery()
    assert(rs.next())
    assertEquals(rs.getInt("a"), 5)
    st = connection.prepareStatement(s"UPDATE $reviewCollection SET n = ? WHERE name = 'p7'")
    st.setInt(1, -7)
    assertEquals(st.executeUpdate(), 1)
    val doc = provider.dao(reviewCollection).find(equal("name", "p7")).resultList().head
    assertEquals(doc.get("n").get.asNumber().intValue(), -7)
  }

  test("execute of an update statement returns false with the update count") {
    val conn = connection.asInstanceOf[MongoJdbcConnection]
    val stmt = conn.createStatement()
    val dao  = conn.getDatabaseProvider.dao("jdbc_regression_exec")
    dao.insertOne(org.mongodb.scala.Document("k" -> 1, "v" -> 1)).result()
    try {
      assertEquals(stmt.execute("UPDATE jdbc_regression_exec SET v = 2 WHERE k = 1"), false)
      assertEquals(stmt.getUpdateCount, 1)
      assertEquals(stmt.getResultSet, null)
      assertEquals(stmt.execute("INSERT INTO jdbc_regression_exec (k, v) VALUES (2, 2)"), false)
      assertEquals(stmt.getUpdateCount, 1)
      assertEquals(stmt.getResultSet, null)
      assertEquals(stmt.execute("DELETE FROM jdbc_regression_exec WHERE k = 2"), false)
      assertEquals(stmt.getUpdateCount, 1)
      assertEquals(stmt.getResultSet, null)
    }
    finally dao.drop().result()
  }

  test("execute of a select returns true and update count -1") {
    val stmt = connection.createStatement()
    stmt.executeUpdate("DELETE FROM table_name WHERE column2 = 123;")
    assertEquals(stmt.execute("SELECT * FROM people"), true)
    assertEquals(stmt.getUpdateCount, -1)
    assert(stmt.getResultSet != null)
  }

  test("execute loop terminates after a previous executeUpdate on the same statement") {
    val stmt = connection.createStatement()
    stmt.executeUpdate("DELETE FROM table_name WHERE column2 = 123;")
    var hasResult  = stmt.execute("SELECT * FROM people WHERE id = 1")
    var iterations = 0
    var finished   = false
    while (!finished && iterations < 10) {
      iterations += 1
      if (hasResult) {
        assert(stmt.getResultSet != null)
      }
      else if (stmt.getUpdateCount == -1) finished = true
      if (!finished) hasResult = stmt.getMoreResults
    }
    assert(finished, "the execute/getMoreResults loop must terminate")
  }

  test("two statements of one connection are not equal") {
    val conn = connection
    val s1   = conn.createStatement()
    val s2   = conn.prepareStatement("SELECT * FROM people")
    assertNotEquals(s1, s2)
    val set = new java.util.HashSet[AnyRef]()
    set.add(s1)
    set.add(s2)
    assertEquals(set.size(), 2)
  }

  test("prepared statements with bound parameters bypass the parse cache") {
    val sql = "SELECT * FROM prepared_cache_bypass WHERE name = ?"
    dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder.withParseCache(256) {
      val before = dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder.parseCacheEstimatedSize
      Seq("secret-token-4711", "secret-token-4712", "secret-token-4713").foreach {
        value =>
          val st = connection.prepareStatement(sql)
          st.setString(1, value)
          st.executeQuery().close()
          st.close()
      }
      val after = dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder.parseCacheEstimatedSize
      assert(after - before < 3L, s"cache grew from $before to $after")
      val keys = dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder.parseCacheKeys
      assert(!keys.exists(_.contains("secret-token")), s"bound value found in cache keys: ${keys.filter(_.contains("secret-token"))}")
    }
  }

  test("a prepared statement without parameters uses the parse cache") {
    val sql = "SELECT * FROM prepared_cache_use_marker LIMIT 1"
    dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder.withParseCache(256) {
      val st = connection.prepareStatement(sql)
      st.executeQuery().close()
      st.close()
      val keys = dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder.parseCacheKeys
      assert(keys.exists(_.contains("prepared_cache_use_marker")), s"cache keys: $keys")
    }
  }

  test("prepared statements with only structured parameters use the parse cache, a text parameter does not") {
    val holder = dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder
    dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder.withParseCache(256) {
      val decimalSql       = "SELECT * FROM prepared_cache_structured_marker WHERE n = ?"
      val decimalStatement = connection.prepareStatement(decimalSql)
      decimalStatement.setBigDecimal(1, new java.math.BigDecimal("1.50"))
      decimalStatement.executeQuery().close()
      decimalStatement.close()
      val mapSql       = "SELECT * FROM prepared_cache_map_marker WHERE data = ?"
      val mapStatement = connection.prepareStatement(mapSql)
      mapStatement.setObject(1, Map("a" -> 1).asJava)
      mapStatement.executeQuery().close()
      mapStatement.close()
      val textSql       = "SELECT * FROM prepared_cache_text_marker WHERE name = ?"
      val textStatement = connection.prepareStatement(textSql)
      textStatement.setString(1, "x")
      textStatement.executeQuery().close()
      textStatement.close()
      val keys = holder.parseCacheKeys
      assert(keys.contains(decimalSql.replace("?", ":mongocamp_p1")), s"cache keys: $keys")
      assert(keys.contains(mapSql.replace("?", ":mongocamp_p1")), s"cache keys: $keys")
      assert(!keys.exists(_.contains("prepared_cache_text_marker")), s"cache keys: $keys")
    }
  }

  test("getMoreResults rejects KEEP_CURRENT_RESULT and invalid values, CLOSE_ALL_RESULTS closes the current result") {
    val st = connection.prepareStatement("SELECT * FROM people LIMIT 1")
    val rs = st.executeQuery()
    intercept[java.sql.SQLFeatureNotSupportedException](st.getMoreResults(java.sql.Statement.KEEP_CURRENT_RESULT))
    intercept[SQLException](st.getMoreResults(42))
    assert(!st.getMoreResults(java.sql.Statement.CLOSE_ALL_RESULTS))
    assert(rs.isClosed)
    st.close()
  }

  test("LIMIT 0 returns no rows, also as a literal and as the decimal -0") {
    val literal = connection.createStatement().executeQuery("SELECT * FROM people LIMIT 0")
    assert(!literal.next())
    val st = connection.prepareStatement("SELECT * FROM people LIMIT ?")
    st.setBigDecimal(1, new java.math.BigDecimal("-0"))
    assert(!st.executeQuery().next())
    st.close()
  }

  test("LIMIT with a decimal that is no integer or out of range is an SQLException with a fitting message") {
    List("2.5", "-1", "3000000000").foreach {
      value =>
        val st = connection.prepareStatement("SELECT * FROM people LIMIT ?")
        st.setBigDecimal(1, new java.math.BigDecimal(value))
        val e = intercept[SQLException](st.executeQuery())
        assert(e.getMessage.contains("must be an integer between 0 and 2147483647"), e.getMessage)
        st.close()
    }
  }

  test("LIMIT with a double parameter that is a whole number is accepted") {
    val st = connection.prepareStatement("SELECT * FROM people LIMIT ?")
    st.setDouble(1, 2.0)
    val rs    = st.executeQuery()
    var count = 0
    while (rs.next()) count += 1
    assertEquals(count, 2)
    st.close()
  }

  test("a sub-path of a nested field resolves on a streaming SELECT * and on a projection of the field") {
    seedReview(
      Document("name" -> "a", "address" -> Document("zip" -> "12345", "city" -> "Berlin")),
      Document("name" -> "b", "address" -> Document("zip" -> "54321", "city" -> "Bonn"))
    )
    List(s"SELECT * FROM $reviewCollection ORDER BY name", s"SELECT address FROM $reviewCollection ORDER BY name").foreach {
      sql =>
        val st = connection.createStatement()
        st.setFetchSize(1)
        val rs = st.executeQuery(sql)
        assert(rs.next(), sql)
        assertEquals(rs.getString("address.zip"), "12345", sql)
        assertEquals(rs.getString("address.city"), "Berlin", sql)
        assert(rs.next(), sql)
        assertEquals(rs.getString("address.zip"), "54321", sql)
        assert(!rs.next(), sql)
        st.close()
    }
  }

  test("re-executing a statement closes the previous ResultSet") {
    val st = connection.prepareStatement("SELECT * FROM people LIMIT 3")
    try {
      val rs1 = st.executeQuery()
      assert(!rs1.isClosed)
      val rs2 = st.executeQuery()
      assert(rs1.isClosed)
      assert(!rs2.isClosed)
    }
    finally st.close()
  }

  test("Statement.close() closes its non-streaming ResultSet") {
    val st = connection.createStatement()
    val rs = st.executeQuery("SELECT * FROM people LIMIT 3")
    assert(rs.next())
    st.close()
    assert(rs.isClosed)
    intercept[SQLException](rs.next())
    intercept[SQLException](rs.getString(1))
  }

  test("closing a ResultSet releases the rows of its row source") {
    val source = new dev.mongocamp.driver.mongodb.jdbc.resultSet.ListRowSource(Vector(Document("a" -> 1), Document("a" -> 2)))
    assertEquals(source.fetched, 2)
    source.close()
    assertEquals(source.fetched, 0)
    assert(source.metadataRows.isEmpty)
    assert(!source.hasNext)
  }

  test("execute returns true for SHOW TABLES and has rows, no update count") {
    seedReview(Document("name" -> "abc"))
    val st = connection.createStatement()
    assertEquals(st.execute("SHOW TABLES"), true)
    assertEquals(st.getUpdateCount, -1)
    val rs = st.getResultSet
    assert(rs != null)
    assert(rs.next())
  }

  test("the execute loop with getMoreResults(CLOSE_CURRENT_RESULT) terminates after an executeUpdate") {
    val stmt = connection.createStatement()
    stmt.executeUpdate("DELETE FROM table_name WHERE column2 = 123;")
    var hasResult  = stmt.execute("SELECT * FROM people WHERE id = 1")
    var iterations = 0
    var finished   = false
    while (!finished && iterations < 10) {
      iterations += 1
      if (!hasResult && stmt.getUpdateCount == -1) finished = true
      if (!finished) hasResult = stmt.getMoreResults(java.sql.Statement.CLOSE_CURRENT_RESULT)
    }
    assert(finished, "the execute/getMoreResults(int) loop must terminate")
  }

  test("a BigDecimal parameter is compared exactly with a double field: 0.1 does not match a double 0.1, 1.5 does") {
    seedParamValue(new org.bson.BsonDouble(0.1))
    assertEquals(deleteWhereParam(new java.math.BigDecimal("0.1")), 0)
    seedParamValue(new org.bson.BsonDouble(1.5))
    assertEquals(deleteWhereParam(new java.math.BigDecimal("1.5")), 1)
  }

  test("a decimal parameter is a scalar in the select list, CONCAT and LIMIT") {
    seedReview(Document("name" -> "a", "n" -> 2), Document("name" -> "b", "n" -> 3), Document("name" -> "c", "n" -> 4))
    var st = connection.prepareStatement(s"SELECT ? AS amount FROM $reviewCollection")
    st.setBigDecimal(1, new java.math.BigDecimal("1.50"))
    var rs = st.executeQuery()
    assert(rs.next())
    assertEquals(rs.getBigDecimal("amount").compareTo(new java.math.BigDecimal("1.5")), 0)
    st = connection.prepareStatement(s"SELECT n * ? AS total FROM $reviewCollection WHERE name = 'b'")
    st.setBigDecimal(1, new java.math.BigDecimal("2"))
    rs = st.executeQuery()
    assert(rs.next())
    assertEquals(rs.getInt("total"), 6)
    st = connection.prepareStatement(s"SELECT CONCAT(name, ?) AS label FROM $reviewCollection WHERE name = 'a'")
    st.setBigDecimal(1, new java.math.BigDecimal("1.50"))
    rs = st.executeQuery()
    assert(rs.next())
    assertEquals(rs.getString("label"), "a1.50")
    st = connection.prepareStatement(s"SELECT name FROM $reviewCollection ORDER BY name LIMIT ?")
    st.setBigDecimal(1, new java.math.BigDecimal("2"))
    rs = st.executeQuery()
    assertEquals(reviewNames(rs), List("a", "b"))
  }

  test("setObject with a Decimal128 binds a Decimal128, also NaN and the infinities") {
    insertParam(org.bson.types.Decimal128.parse("1.50"))
    assertEquals(storedData(), new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse("1.50")))
    insertParam(org.bson.types.Decimal128.POSITIVE_INFINITY)
    assertEquals(storedData(), new org.bson.BsonDecimal128(org.bson.types.Decimal128.POSITIVE_INFINITY))
    insertParam(org.bson.types.Decimal128.NaN)
    assert(storedData().asDecimal128().getValue.isNaN)
  }

  test("a BigDecimal that does not fit Decimal128 leaves no earlier value bound for that index") {
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    st.setInt(2, 5)
    intercept[SQLException](st.setBigDecimal(2, new java.math.BigDecimal("1." + "1" * 40)))
    intercept[SQLException](st.executeUpdate())
  }

  private def insertWith(bind: java.sql.PreparedStatement => Unit): org.bson.BsonValue = {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    st.setString(1, "n1")
    bind(st)
    st.executeUpdate()
    storedData()
  }

  test("setBytes and setURL with null behave like setNull") {
    val expected = insertWith(_.setNull(2, java.sql.Types.NULL))
    assertEquals(insertWith(_.setBytes(2, null)), expected)
    assertEquals(insertWith(_.setURL(2, null)), expected)
  }

  test("setBytes stores the same value as setObject with a byte array") {
    val bytes     = Array[Byte](1, 2, 3)
    val viaObject = insertWith(_.setObject(2, bytes))
    val viaBytes  = insertWith(_.setBytes(2, bytes))
    assertEquals(viaBytes, viaObject)
    assertEquals(viaBytes, new org.bson.BsonBinary(bytes))
  }

  test("getBytes of a result set reads BSON binary and the list of numbers of 3.3.7") {
    cleanDocumentParam()
    provider.dao(documentParamCollection).insertOne(Document("name" -> "n1", "data" -> new org.bson.BsonBinary(Array[Byte](1, 2, 3)))).result()
    val rs = connection.createStatement().executeQuery("SELECT data FROM prepared_document_param")
    assert(rs.next())
    assertEquals(rs.getBytes("data").toList, List[Byte](1, 2, 3))
    assertEquals(rs.getBytes(1).toList, List[Byte](1, 2, 3))
  }

  private def insertBinaryRows(rows: (String, Array[Byte])*): Unit = {
    cleanDocumentParam()
    val st = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    rows.foreach {
      case (name, bytes) =>
        st.setString(1, name)
        st.setBytes(2, bytes)
        st.executeUpdate()
    }
  }

  private def namesWhere(sql: String)(bind: java.sql.PreparedStatement => Unit): List[String] = {
    val st = connection.prepareStatement(sql)
    bind(st)
    val rs = st.executeQuery()
    val b  = List.newBuilder[String]
    while (rs.next()) b += rs.getString("name")
    b.result().sorted
  }

  test("getString of binary is the number list, getObject and getBytes return the bytes") {
    insertBinaryRows("n1" -> Array[Byte](1, 2, 3))
    val rs = connection.createStatement().executeQuery("SELECT data FROM prepared_document_param")
    assert(rs.next())
    assertEquals(rs.getString("data"), "[1,2,3]")
    assertEquals(rs.getObject("data").asInstanceOf[Array[Byte]].toList, List[Byte](1, 2, 3))
    assertEquals(rs.getBytes("data").toList, List[Byte](1, 2, 3))
    // getObject hands out a copy: changing it does not change the value of the row
    rs.getObject("data").asInstanceOf[Array[Byte]](0) = 9
    rs.getObject(1).asInstanceOf[Array[Byte]](1) = 9
    assertEquals(rs.getObject("data").asInstanceOf[Array[Byte]].toList, List[Byte](1, 2, 3))
    assertEquals(rs.getBytes("data").toList, List[Byte](1, 2, 3))
  }

  test("a reused byte buffer keeps the value of every batch entry") {
    cleanDocumentParam()
    val st  = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    val buf = new Array[Byte](3)
    java.util.Arrays.fill(buf, 1.toByte)
    st.setString(1, "a")
    st.setBytes(2, buf)
    st.addBatch()
    java.util.Arrays.fill(buf, 2.toByte)
    st.setString(1, "b")
    st.setBytes(2, buf)
    st.addBatch()
    st.executeBatch()
    val stored = provider
      .dao(documentParamCollection)
      .find()
      .resultList()
      .map {
        d =>
          val b = d.toBsonDocument
          b.getString("name").getValue -> b.getBinary("data").getData.toList
      }
      .toMap
    assertEquals(stored, Map("a" -> List[Byte](1, 1, 1), "b" -> List[Byte](2, 2, 2)))
  }

  test("a changed byte buffer after setBytes does not change the bound value") {
    cleanDocumentParam()
    val st  = connection.prepareStatement("INSERT INTO prepared_document_param (name, data) VALUES (?, ?)")
    val buf = Array[Byte](1, 2, 3)
    st.setString(1, "a")
    st.setBytes(2, buf)
    buf(0) = 9
    st.executeUpdate()
    assertEquals(storedData(), new org.bson.BsonBinary(Array[Byte](1, 2, 3)))
  }

  test("byte array parameters in WHERE =, IN and UPDATE SET round-trip") {
    insertBinaryRows("n1" -> Array[Byte](1, 2, 3), "n2" -> Array[Byte](4, 5))
    assertEquals(namesWhere("SELECT name FROM prepared_document_param WHERE data = ?")(_.setBytes(1, Array[Byte](1, 2, 3))), List("n1"))
    assertEquals(
      namesWhere("SELECT name FROM prepared_document_param WHERE data IN (?, ?)") {
        st =>
          st.setBytes(1, Array[Byte](1, 2, 3))
          st.setBytes(2, Array[Byte](4, 5))
      },
      List("n1", "n2")
    )
    val update = connection.prepareStatement("UPDATE prepared_document_param SET data = ? WHERE name = 'n1'")
    update.setBytes(1, Array[Byte](9, 9))
    assertEquals(update.executeUpdate(), 1)
    assertEquals(namesWhere("SELECT name FROM prepared_document_param WHERE data = ?")(_.setBytes(1, Array[Byte](9, 9))), List("n1"))
  }

  test("a byte array parameter in ORDER BY and the select list is named in the message") {
    insertBinaryRows("n1" -> Array[Byte](1, 2, 3))
    List("SELECT * FROM prepared_document_param ORDER BY ?", "SELECT ? FROM prepared_document_param").foreach {
      sql =>
        val st = connection.prepareStatement(sql)
        st.setBytes(1, Array[Byte](1, 2, 3))
        val e = intercept[SQLException](st.executeQuery())
        assert(e.getMessage.contains("a byte array parameter"), e.getMessage)
    }
  }

  test("a statement obtained before the close of its connection throws and does not open a new client") {
    val own         = java.sql.DriverManager.getConnection(dev.mongocamp.driver.mongodb.test.TestServer.jdbcUrl, new java.util.Properties())
    val st          = own.prepareStatement("SELECT * FROM people")
    val ownProvider = own.asInstanceOf[MongoJdbcConnection].getDatabaseProvider
    own.close()
    val generation = ownProvider.clientGeneration
    intercept[SQLException](st.executeQuery())
    intercept[SQLException](st.execute())
    assertEquals(ownProvider.clientGeneration, generation)
  }

  test("a LIKE pattern with more than 10 wildcards is rejected with a SQLException") {
    val st = connection.prepareStatement("SELECT * FROM people WHERE name LIKE ?")
    st.setString(1, "%a" * 11)
    intercept[SQLException](st.executeQuery())
    intercept[SQLException](connection.createStatement().executeQuery("SELECT * FROM people WHERE name LIKE '" + "%a" * 11 + "'"))
  }

}

case class ParamHolder(m: Map[String, Any])

/** A Number whose toString is SQL text. */
class SqlLikeNumber extends Number {
  override def intValue(): Int       = 1
  override def longValue(): Long     = 1L
  override def floatValue(): Float   = 1f
  override def doubleValue(): Double = 1d
  override def toString: String      = "1) OR (1=1"
}
