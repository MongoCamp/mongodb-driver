package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters.equal
import java.io.InputStream
import java.io.Reader
import java.net.URL
import java.sql.Date
import java.sql.SQLException
import java.sql.Time
import java.sql.Timestamp
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

class MongoPreparedStatementSuite extends BaseJdbcSuite {
  var preparedStatement: MongoPreparedStatement = _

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
    assertEquals(preparedStatement.getString(1), "null")
  }

  test("setBoolean should set boolean parameter") {
    preparedStatement.setBoolean(1, true)
    assert(preparedStatement.getBoolean(1))
  }

  test("setByte should set byte parameter") {
    preparedStatement.setByte(1, 1.toByte)
    assertEquals(preparedStatement.getByte(1), 1.toByte)
  }

  test("setShort should set short parameter") {
    preparedStatement.setShort(1, 1.toShort)
    assertEquals(preparedStatement.getShort(1), 1.toShort)
  }

  test("setInt should set int parameter") {
    preparedStatement.setInt(1, 1)
    assertEquals(preparedStatement.getInt(1), 1)
  }

  test("setLong should set long parameter") {
    preparedStatement.setLong(1, 1L)
    assertEquals(preparedStatement.getLong(1), 1L)
  }

  test("setFloat should set float parameter") {
    preparedStatement.setFloat(1, 1.0f)
    assertEquals(preparedStatement.getFloat(1), 1.0f)
  }

  test("setDouble should set double parameter") {
    preparedStatement.setDouble(1, 1.0)
    assertEquals(preparedStatement.getDouble(1), 1.0)
  }

  test("setBigDecimal should set BigDecimal parameter") {
    preparedStatement.setBigDecimal(1, new java.math.BigDecimal("1.0"))
    assertEquals(preparedStatement.getBigDecimal(1), new java.math.BigDecimal(1.0))
  }

  test("setString should set string parameter") {
    preparedStatement.setString(1, "test")
    assertEquals(preparedStatement.getString(1), "test")
  }

  test("setBytes should set byte array parameter") {
    val bytes = Array[Byte](1.toByte, 2.toByte, 3.toByte)
    preparedStatement.setBytes(1, bytes)
    assertEquals(preparedStatement.getBytes(1).toList, bytes.toList)
  }

  test("setDate should set date parameter") {
    val date = Date.valueOf("2021-01-01")
    preparedStatement.setDate(1, date)
    assertEquals(preparedStatement.getDate(1), date)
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
      assertEquals(preparedStatement.getDate(1).toString, "2020-12-31")
      assertEquals(preparedStatement.getDate(1), Date.valueOf("2020-12-31"))
    }
    withDefaultTimeZone("Asia/Tokyo") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(preparedStatement.getDate(1), Date.valueOf("2021-01-01"))
    }
  }

  test("getDate with calendar should use the time zone of the calendar") {
    withDefaultTimeZone("America/New_York") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(preparedStatement.getDate(1, calendar("UTC")), Date.valueOf("2021-01-01"))
      assertEquals(preparedStatement.getDate(1, calendar("America/Los_Angeles")), Date.valueOf("2020-12-31"))
      assertEquals(preparedStatement.getDate(1, null), Date.valueOf("2020-12-31"))
    }
  }

  test("setDate with calendar should store midnight in the time zone of the calendar") {
    preparedStatement.setDate(1, Date.valueOf("2021-01-01"), calendar("UTC"))
    assertEquals(preparedStatement.getString(1), "2021-01-01T00:00:00Z")
    assertEquals(preparedStatement.getDate(1, calendar("UTC")), Date.valueOf("2021-01-01"))
    preparedStatement.setDate(1, Date.valueOf("2021-01-01"), calendar("Asia/Tokyo"))
    assertEquals(preparedStatement.getString(1), "2020-12-31T15:00:00Z")
    assertEquals(preparedStatement.getDate(1, calendar("Asia/Tokyo")), Date.valueOf("2021-01-01"))
    preparedStatement.setDate(1, Date.valueOf("2021-01-01"), null)
    assertEquals(preparedStatement.getDate(1), Date.valueOf("2021-01-01"))
    preparedStatement.setDate(1, null, calendar("UTC"))
    assertEquals(preparedStatement.getDate(1), null)
  }

  test("timestamp with calendar should keep the instant") {
    preparedStatement.setTimestamp(1, Timestamp.from(storedInstant), calendar("Asia/Tokyo"))
    assertEquals(preparedStatement.getString(1), "2021-01-01T00:00:00Z")
    assertEquals(preparedStatement.getTimestamp(1, calendar("America/New_York")).toInstant, storedInstant)
  }

  test("getTime should return the time on 1970-01-01 in the default time zone") {
    withDefaultTimeZone("America/New_York") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(preparedStatement.getTime(1), Time.valueOf("19:00:00"))
      assertEquals(preparedStatement.getTime(1).toString, "19:00:00")
    }
  }

  test("getTime with calendar should use the time zone of the calendar") {
    withDefaultTimeZone("America/New_York") {
      preparedStatement.setTimestamp(1, Timestamp.from(storedInstant))
      assertEquals(preparedStatement.getTime(1, calendar("UTC")), Time.valueOf("00:00:00"))
      assertEquals(preparedStatement.getTime(1, calendar("Asia/Tokyo")), Time.valueOf("09:00:00"))
      assertEquals(preparedStatement.getTime(1, null), Time.valueOf("19:00:00"))
    }
  }

  test("setTime with calendar should store the time on 1970-01-01 in the time zone of the calendar") {
    val time = Time.valueOf("10:15:30")
    preparedStatement.setTime(1, time, calendar("UTC"))
    assertEquals(preparedStatement.getString(1), "1970-01-01T10:15:30Z")
    assertEquals(preparedStatement.getTime(1, calendar("UTC")), time)
    preparedStatement.setTime(1, time, calendar("Asia/Tokyo"))
    assertEquals(preparedStatement.getString(1), "1970-01-01T01:15:30Z")
    assertEquals(preparedStatement.getTime(1, calendar("Asia/Tokyo")), time)
    preparedStatement.setTime(1, time, null)
    assertEquals(preparedStatement.getTime(1), time)
    preparedStatement.setTime(1, null, calendar("UTC"))
    assertEquals(preparedStatement.getTime(1), null)
  }

  test("date getters should return null for missing or invalid parameters") {
    preparedStatement.clearParameters()
    assertEquals(preparedStatement.getDate(1), null)
    assertEquals(preparedStatement.getDate(1, calendar("UTC")), null)
    assertEquals(preparedStatement.getTime(1), null)
    assertEquals(preparedStatement.getTimestamp(1), null)
    preparedStatement.setString(1, "no date")
    assertEquals(preparedStatement.getDate(1), null)
    assertEquals(preparedStatement.getTimestamp(1), null)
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
        assertEquals(preparedStatement.getString(1), "2021-01-01T00:00:00Z", value.getClass.getName)
        assertEquals(preparedStatement.getTimestamp(1).toInstant, storedInstant, value.getClass.getName)
      }
    )
  }

  test("setObject should convert local date values in the default time zone") {
    val localDate     = java.time.LocalDate.of(2021, 1, 1)
    val localDateTime = java.time.LocalDateTime.of(2021, 1, 1, 10, 15, 30)
    val zoneId        = java.time.ZoneId.systemDefault()
    preparedStatement.setObject(1, localDate)
    assertEquals(preparedStatement.getString(1), localDate.atStartOfDay(zoneId).toInstant.toString)
    assertEquals(preparedStatement.getDate(1), Date.valueOf(localDate))
    preparedStatement.setObject(1, localDateTime)
    assertEquals(preparedStatement.getString(1), localDateTime.atZone(zoneId).toInstant.toString)
    preparedStatement.setObject(1, new org.joda.time.LocalDate(2021, 1, 1))
    assertEquals(preparedStatement.getDate(1), Date.valueOf(localDate))
    preparedStatement.setObject(1, new org.joda.time.LocalDateTime(2021, 1, 1, 10, 15, 30))
    assertEquals(preparedStatement.getString(1), localDateTime.atZone(zoneId).toInstant.toString)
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
    assertEquals(preparedStatement.getTime(1), time)
  }

  test("setTimestamp should set timestamp parameter") {
    val timestamp = new Timestamp(System.currentTimeMillis())
    preparedStatement.setTimestamp(1, timestamp)
    assertEquals(preparedStatement.getTimestamp(1), timestamp)
  }

  test("clearParameters should clear all parameters") {
    preparedStatement.setString(1, "test")
    preparedStatement.clearParameters()
    assertEquals(preparedStatement.getString(1), null)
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

  test("getGeneratedKeys should return null") {
    assertEquals(preparedStatement.getGeneratedKeys, null)
  }

  test("getResultSetHoldability should return 0") {
    assertEquals(preparedStatement.getResultSetHoldability, 0)
  }

  test("isPoolable should return false") {
    assert(!preparedStatement.isPoolable)
  }

  test("isCloseOnCompletion should return false") {
    assert(!preparedStatement.isCloseOnCompletion)
  }

  test("wasNull should return false") {
    assert(!preparedStatement.wasNull())
  }

  test("getObject should return the parameter value") {
    preparedStatement.setString(1, "test")
    assertEquals(preparedStatement.getObject(1), "test")
  }

  test("getURL should return the URL parameter") {
    preparedStatement.setString(1, "http://example.com")
    assertEquals(preparedStatement.getURL(1), new java.net.URL("http://example.com"))
  }

  test("setObject should return an string") {
    preparedStatement.setObject(1, "value")
    assertEquals(preparedStatement.getString(1), "value")
    preparedStatement.setObject(1, "value1", java.sql.Types.VARCHAR)
    assertEquals(preparedStatement.getString(1), "value1")
    preparedStatement.setObject(1, "value2", java.sql.Types.VARCHAR, 0)
    assertEquals(preparedStatement.getString(1), "value2")
    preparedStatement.setObject(1, null)
    assertEquals(preparedStatement.getString(1), "null")
    preparedStatement.setObject(1, List(1, 2, 3))
    assertEquals(preparedStatement.getString(1), "[1,2,3]")
    preparedStatement.setObject(1, List("hallo", "world"))
    assertEquals(preparedStatement.getString(1), "[\"hallo\",\"world\"]")
  }

  test("set URL should set the URL parameter") {
    preparedStatement.setURL(1, new java.net.URL("http://example.com"))
    assertEquals(preparedStatement.getURL(1), new java.net.URL("http://example.com"))
    assertEquals(preparedStatement.getString(1), "http://example.com")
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
    preparedStatement.setURL(1, new URL("http://example.com"))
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
    assertEquals(ps.getString(1), "O'Neil")
    ps.setCharacterStream(1, new java.io.StringReader("reader"), 6)
    assertEquals(ps.getString(1), "reader")
    ps.setNCharacterStream(1, new java.io.StringReader("nreader"))
    assertEquals(ps.getString(1), "nreader")
    ps.setClob(1, new java.io.StringReader("clob"), 4L)
    assertEquals(ps.getString(1), "clob")
    ps.setNClob(1, new java.io.StringReader("nclob"))
    assertEquals(ps.getString(1), "nclob")
    // characterization: a null parameter is stored as the SQL text "null"
    ps.setNString(1, null)
    assertEquals(ps.getString(1), "null")
  }

  test("getString of a bound parameter keeps quotes inside the value") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setString(1, "it's a 'test'")
    assertEquals(ps.getString(1), "it's a 'test'")
    ps.setTimestamp(1, new Timestamp(0))
    assertEquals(ps.getString(1), "1970-01-01T00:00:00Z")
  }

  test("setCharacterStream and setClob with a length read at most that many characters") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setCharacterStream(1, new java.io.StringReader("abcdef"), 3)
    assertEquals(ps.getString(1), "abc")
    ps.setCharacterStream(1, new java.io.StringReader("abcdef"), 3L)
    assertEquals(ps.getString(1), "abc")
    ps.setClob(1, new java.io.StringReader("abcdef"), 2L)
    assertEquals(ps.getString(1), "ab")
    ps.setNClob(1, new java.io.StringReader("abcdef"), 4L)
    assertEquals(ps.getString(1), "abcd")
    ps.setNCharacterStream(1, new java.io.StringReader("abcdef"), 0L)
    assertEquals(ps.getString(1), "")
    ps.setClob(1, new java.io.StringReader("abc"), 10L)
    assertEquals(ps.getString(1), "abc")
  }

  test("setObject binds java.util.Collection and object arrays like a Scala Iterable") {
    preparedStatement.setObject(1, java.util.List.of("a", "b"))
    assertEquals(preparedStatement.getString(1), "[\"a\",\"b\"]")
    preparedStatement.setObject(1, new java.util.LinkedHashSet[String](java.util.Arrays.asList("a", "b")))
    assertEquals(preparedStatement.getString(1), "[\"a\",\"b\"]")
    preparedStatement.setObject(1, java.util.List.of(1, 2, 3))
    assertEquals(preparedStatement.getString(1), "[1,2,3]")
    preparedStatement.setObject(1, Array("a", "b"))
    assertEquals(preparedStatement.getString(1), "[\"a\",\"b\"]")
    preparedStatement.setObject(1, Array(1, 2, 3))
    assertEquals(preparedStatement.getString(1), "[1,2,3]")
  }

  test("characterization: setObject keeps Array[Byte] as bytes") {
    preparedStatement.setObject(1, Array[Byte](1, 2, 3))
    assertEquals(preparedStatement.getString(1), "[1,2,3]")
  }

  test("setObject with a java.util.Collection or array rejects double quotes like an Iterable") {
    intercept[SQLException](preparedStatement.setObject(1, java.util.List.of("a\"b")))
    intercept[SQLException](preparedStatement.setObject(1, java.util.Set.of("a\"b")))
    intercept[SQLException](preparedStatement.setObject(1, Array("a\"b")))
    intercept[SQLException](preparedStatement.setObject(1, List("a\"b")))
  }

  test("setObject with a java.util.Collection or array containing a single quote behaves like an Iterable") {
    def render(x: Any): String = {
      preparedStatement.setObject(1, x)
      preparedStatement.getString(1)
    }
    val expected = render(List("it's"))
    assertEquals(render(java.util.List.of("it's")), expected)
    assertEquals(render(Array("it's")), expected)
  }

  test("setObject with an Iterable cannot comment out the rest of a DELETE") {
    val before = PersonDAO.count().result()
    val del    = newStatement("DELETE FROM people WHERE name = ? AND guid = ?")
    intercept[SQLException](del.setObject(1, List("a\"] OR 1=1 --")))
    del.setString(2, "no-such-guid")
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

  test("batch methods throw SQLFeatureNotSupportedException instead of doing nothing") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    assertThrowsFeatureNotSupportedException(ps.addBatch())
    assertThrowsFeatureNotSupportedException(ps.addBatch("select * from people"))
    assertThrowsFeatureNotSupportedException(ps.executeBatch())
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
    finally {
      PersonDAO.deleteOne(equal("guid", "jdbc-oneil-target")).result()
    }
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

      val nul = newStatement("SELECT * FROM people WHERE name = ?")
      nul.setString(1, null)
      assertEquals(nul.executeQuery().next(), false)
    }
    finally {
      PersonDAO.deleteOne(equal("guid", "jdbc-null-text-target")).result()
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
    Seq[Any](new StringBuilder("x' OR name <> '"), new java.lang.StringBuilder("x' OR name <> '"), java.lang.Character.valueOf('\''), java.util.concurrent.TimeUnit.SECONDS)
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

  test("setObject with an Iterable element containing a double quote is rejected") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    Seq[Any](List("a\" OR name <> \""), List("a\"] OR 1=1 OR name = [\"b"), Seq(Map("k\"" -> 1))).foreach {
      payload =>
        intercept[SQLException](ps.setObject(1, payload))
    }
  }

  test("setObject with Iterable keeps rendering safe values (characterization)") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setObject(1, List("it's", "back\\slash\\", "line\nbreak"))
    assertEquals(ps.getString(1), "[\"it's\",\"back\\\\slash\\\\\",\"line\\nbreak\"]")
    ps.setObject(1, Array[Byte](1, 2, 3))
    assertEquals(ps.getString(1), "[1,2,3]")
  }

  private def renderParameter(x: Any): String = {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    ps.setObject(1, x)
    ps.getString(1)
  }

  private def jList(xs: Any*): java.util.List[Any] = {
    val list = new java.util.ArrayList[Any]()
    xs.foreach(x => list.add(x))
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

  test("setObject rejects double quotes in nested Java collections, arrays and maps at every depth") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    val quoted = new java.util.HashMap[String, Any]()
    quoted.put("k", "a\"b")
    val quotedKey = new java.util.HashMap[String, Any]()
    quotedKey.put("k\"", 1)
    Seq[Any](
      jList(jList("a\"b")),
      jList(jList(jList("a\"] OR 1=1 --"))),
      Array(Array("a\"b")),
      Array[Any](jList(Array("a\"b"))),
      jList(Array[Any](jList("a\"b"))),
      List(jList("a\"b")),
      jList(quoted),
      jList(quotedKey),
      List(quotedKey),
      Array[Any](quotedKey),
      Map("k\"" -> 1),
      quotedKey,
      quoted
    ).foreach {
      payload =>
        intercept[SQLException](ps.setObject(1, payload))
    }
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
    (1 to 5000).foreach(_ => deep = jList(deep))
    intercept[SQLException](ps.setObject(1, deep))
    var deepArray: Any = "x"
    (1 to 5000).foreach(_ => deepArray = Array[Any](deepArray))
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

  test("characterization: Iterable parameters accept an even and reject an odd number of backslashes before a double quote") {
    val ps = newStatement("SELECT * FROM people WHERE name = ?")
    // JSON of "a\\" is "a\\\\": the closing quote follows two backslashes (even): accepted
    ps.setObject(1, List("a\\"))
    assertEquals(ps.getString(1), "[\"a\\\\\"]")
    // JSON of a"b is a\"b: one backslash before the quote (odd): rejected
    intercept[SQLException](ps.setObject(1, List("a\"b")))
    // JSON of a\"b is a\\\"b: three backslashes before the quote (odd): rejected
    intercept[SQLException](ps.setObject(1, List("a\\\"b")))
    // JSON of a\\"b is a\\\\\"b: five backslashes (odd): rejected, four before the closing quote of an element are fine
    intercept[SQLException](ps.setObject(1, List("a\\\\\"b")))
    ps.setObject(1, List("a\\\\"))
    assertEquals(ps.getString(1), "[\"a\\\\\\\\\"]")
  }
}
