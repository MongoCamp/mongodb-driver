package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import java.sql._
import java.time.ZoneId
import java.util.Calendar
import java.util.TimeZone
import org.joda.time.DateTime
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.model.Updates

class MongoDbResultSetSuite extends BaseJdbcSuite {

  def initializeResultSet(): ResultSet = {
    val data = List(
      Document("id" -> 1, "name" -> "test_name", "active"    -> true, "date" -> new DateTime("2021-01-01T00:00:00Z").toDate),
      Document("id" -> 2, "name" -> "another_name", "active" -> false)
    )
    val resultSet = new MongoDbResultSet(null, data, 0)
    resultSet
  }

  test("next() should move to the next row") {
    val resultSet = initializeResultSet()
    assert(resultSet.next())
    assertEquals(resultSet.getInt("id"), 1)
    assert(resultSet.next())
    assertEquals(resultSet.getInt("id"), 2)
    assert(!resultSet.next())
  }

  test("wasNull() should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.wasNull())
  }

  test("getString() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getString("name"), "test_name")
  }

  test("getString() throws SQLException for an unknown column") {
    val resultSet = initializeResultSet()
    resultSet.next()
    intercept[SQLException](resultSet.getString("does_not_exist"))
  }

  test("label based getters throw SQLException for an unknown column") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val label = "does_not_exist"
    intercept[SQLException](resultSet.getBoolean(label))
    intercept[SQLException](resultSet.getByte(label))
    intercept[SQLException](resultSet.getShort(label))
    intercept[SQLException](resultSet.getInt(label))
    intercept[SQLException](resultSet.getLong(label))
    intercept[SQLException](resultSet.getFloat(label))
    intercept[SQLException](resultSet.getDouble(label))
    intercept[SQLException](resultSet.getObject(label))
    intercept[SQLException](resultSet.getTimestamp(label))
    intercept[SQLException](resultSet.getDate(label))
    intercept[SQLException](resultSet.getTime(label))
    intercept[SQLException](resultSet.getBytes(label))
  }

  test("getString() returns null for a known column missing in the current row") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.next()
    assertEquals(resultSet.getString("date"), null)
  }

  private val nullAwareGetters: List[(String, String, ResultSet => String => Any, Any)] = List(
    ("getString", "name", rs => rs.getString, null),
    ("getBoolean", "active", rs => rs.getBoolean, false),
    ("getByte", "id", rs => rs.getByte, 0.toByte),
    ("getShort", "id", rs => rs.getShort, 0.toShort),
    ("getInt", "id", rs => rs.getInt, 0),
    ("getLong", "id", rs => rs.getLong, 0L),
    ("getFloat", "id", rs => rs.getFloat, 0f),
    ("getDouble", "id", rs => rs.getDouble, 0d),
    ("getBigDecimal", "id", rs => rs.getBigDecimal, null),
    ("getDate", "date", rs => rs.getDate, null),
    ("getTime", "date", rs => rs.getTime, null),
    ("getTimestamp", "date", rs => rs.getTimestamp, null),
    ("getBytes", "id", rs => rs.getBytes, null)
  )

  nullAwareGetters.foreach {
    case (name, presentColumn, getter, missingDefault) =>
      test(s"$name by label: unknown label throws, missing value sets wasNull, present value clears it") {
        val resultSet = initializeResultSet()
        resultSet.next()
        intercept[SQLException](getter(resultSet)("does_not_exist"))
        getter(resultSet)(presentColumn)
        assert(!resultSet.wasNull(), "wasNull after a present value")
        resultSet.next()
        // the second document has no `date`, and `name`/`active`/`id` are present in it
        val missingColumn = "date"
        val value         = getter(resultSet)(missingColumn)
        assert(resultSet.wasNull(), "wasNull after a missing value")
        assertEquals(value, missingDefault)
        getter(resultSet)(presentColumn match {
          case "date" => "id"
          case other  => other
        })
        if (presentColumn != "date") assert(!resultSet.wasNull(), "wasNull is reset by the next getter")
      }
  }

  test("getBlob, getURL and typed getObject return null for a missing value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.next()
    assertEquals(resultSet.getBlob("date"), null)
    assertEquals(resultSet.getURL("date"), null)
    assertEquals(resultSet.getObject("date", classOf[java.util.Date]), null)
    assertEquals(resultSet.getBlob(4), null)
    assertEquals(resultSet.getURL(4), null)
    assertEquals(resultSet.getObject(4, classOf[java.util.Date]), null)
    assert(resultSet.wasNull())
  }

  test("getBoolean() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assert(resultSet.getBoolean("active"))
  }

  test("getInt() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getInt("id"), 1)
  }

  test("getByte() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getByte("id"), 1.toByte)
  }

  test("getBytes() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getByte("id"), 1.toByte)
  }

  test("getShort() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getShort("id"), 1.toShort)
  }

  test("getFloat() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getFloat("id"), 1.toFloat)
  }

  test("getDouble() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getDouble("id"), 1.0)
  }

  test("getBigDecimal() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getBigDecimal("id"), new java.math.BigDecimal(1))
    assertEquals(resultSet.getBigDecimal("id", 1), new java.math.BigDecimal(1).setScale(1))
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

  test("getDate() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getDate("date").toString, storedInstant.atZone(ZoneId.systemDefault()).toLocalDate.toString)
    assertEquals(resultSet.getDate(4), resultSet.getDate("date"))
  }

  test("getDate() should return the date normalized to midnight") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val expected = storedInstant.atZone(ZoneId.systemDefault()).toLocalDate
    assertEquals(resultSet.getDate("date").getTime, expected.atStartOfDay(ZoneId.systemDefault()).toInstant.toEpochMilli)
  }

  test("getDate() should use the default time zone") {
    withDefaultTimeZone("America/New_York") {
      val resultSet = initializeResultSet()
      resultSet.next()
      assertEquals(resultSet.getDate("date").toString, "2020-12-31")
    }
    withDefaultTimeZone("Asia/Tokyo") {
      val resultSet = initializeResultSet()
      resultSet.next()
      assertEquals(resultSet.getDate("date").toString, "2021-01-01")
    }
  }

  test("getDate() with calendar should use the time zone of the calendar") {
    withDefaultTimeZone("America/New_York") {
      val resultSet = initializeResultSet()
      resultSet.next()
      assertEquals(resultSet.getDate("date", calendar("UTC")).toString, "2021-01-01")
      assertEquals(resultSet.getDate(4, calendar("UTC")).toString, "2021-01-01")
      assertEquals(resultSet.getDate("date", calendar("America/Los_Angeles")).toString, "2020-12-31")
      assertEquals(resultSet.getDate("date", null).toString, "2020-12-31")
    }
  }

  test("getTime() with calendar should use the time zone of the calendar") {
    withDefaultTimeZone("America/New_York") {
      val resultSet = initializeResultSet()
      resultSet.next()
      assertEquals(resultSet.getTime("date", calendar("UTC")), Time.valueOf("00:00:00"))
      assertEquals(resultSet.getTime(4, calendar("Asia/Tokyo")), Time.valueOf("09:00:00"))
      assertEquals(resultSet.getTime("date", null), Time.valueOf("19:00:00"))
    }
  }

  test("getTimestamp() with calendar should return the stored instant") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getTimestamp("date", calendar("America/New_York")).toInstant, storedInstant)
    assertEquals(resultSet.getTimestamp(4, calendar("UTC")).toInstant, storedInstant)
  }

  test("date getters should return null for missing values") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.next()
    assertEquals(resultSet.getDate("date"), null)
    assertEquals(resultSet.getDate("date", calendar("UTC")), null)
    assertEquals(resultSet.getTime("date"), null)
    assertEquals(resultSet.getTime("date", calendar("UTC")), null)
    assertEquals(resultSet.getTimestamp("date"), null)
    assertEquals(resultSet.getTimestamp("date", calendar("UTC")), null)
  }

  test("getTime() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getTime("date").toLocalTime, storedInstant.atZone(ZoneId.systemDefault()).toLocalTime)
    assertEquals(resultSet.getTime(4), resultSet.getTime("date"))
  }

  test("getTime() should return the time on 1970-01-01 in the default time zone") {
    withDefaultTimeZone("America/New_York") {
      val resultSet = initializeResultSet()
      resultSet.next()
      assertEquals(resultSet.getTime("date"), Time.valueOf("19:00:00"))
      assertEquals(resultSet.getTime("date").toString, "19:00:00")
    }
    withDefaultTimeZone("Asia/Tokyo") {
      val resultSet = initializeResultSet()
      resultSet.next()
      assertEquals(resultSet.getTime("date"), Time.valueOf("09:00:00"))
    }
  }

  test("getTimestamp() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getTimestamp("date").toInstant.toString, "2021-01-01T00:00:00Z")
  }

  test("isBeforeFirst() should return true initially") {
    val resultSet = initializeResultSet()
    assert(resultSet.isBeforeFirst)
  }

  test("isAfterLast() should return false initially") {
    val resultSet = initializeResultSet()
    assert(!resultSet.isAfterLast)
  }

  test("isFirst() should return true after first next()") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assert(resultSet.isFirst)
  }

  test("isLast() should return true after last next()") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.next()
    assert(resultSet.isLast)
  }

  test("getRow() should return the correct row number") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getRow, 1)
  }

  test("absolute() should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.absolute(1))
  }

  test("relative() should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.relative(1))
  }

  test("previous() should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.previous())
  }

  test("getFetchDirection() should return FETCH_FORWARD") {
    val resultSet = initializeResultSet()
    assertEquals(resultSet.getFetchDirection, ResultSet.FETCH_FORWARD)
  }

  test("getFetchSize() should return 1") {
    val resultSet = initializeResultSet()
    assertEquals(resultSet.getFetchSize, 1)
  }

  test("getType() should return TYPE_FORWARD_ONLY") {
    val resultSet = initializeResultSet()
    assertEquals(resultSet.getType, ResultSet.TYPE_FORWARD_ONLY)
  }

  test("getObject() should return the correct value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getObject("id"), 1.asInstanceOf[AnyRef])
  }

  test("updateString() should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateString("name", "updated_name")
    assertEquals(resultSet.getString("name"), "updated_name")
  }

  test("insertRow() should insert a new row") {
    intercept[SQLFeatureNotSupportedException] {
      val resultSet = initializeResultSet()
      resultSet.moveToInsertRow()
      resultSet.updateInt("id", 3)
      resultSet.updateString("name", "new_name")
      resultSet.updateBoolean("active", true)
      resultSet.insertRow()
    }
  }

  test("updateRow() should update the current row") {
    val resultSet = connection.createStatement().executeQuery("select _id, id, name, age from people where age < 30 order by id asc")
    resultSet.next()
    resultSet.updateString("name", "updated_name")
    resultSet.updateRow()
    assertEquals(resultSet.getString("name"), "updated_name")
    resultSet.refreshRow()
    val document = connection.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.dao("people").find("id", resultSet.getLong("id")).result()
    assertEquals(document, resultSet.asInstanceOf[MongoDbResultSet].getDocument)
  }

  test("deleteRow() should delete the current row") {
    val resultSet = connection.createStatement().executeQuery("select _id, id, name, age from people where id = 10")
    resultSet.next()
    resultSet.deleteRow()
    assert(!resultSet.next())
    val document = connection.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.dao("people").find("id", 10).resultOption()
    assert(document.isEmpty)
  }

  test("refreshRow() should refresh the current row") {
    val resultSet = connection.createStatement().executeQuery("select _id, id, name, age from people where id = 42")
    resultSet.next()
    assertEquals(resultSet.getString("name"), "Aisha Buckner")
    connection.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.dao("people").updateOne(Map("id" -> 42), Updates.set("name", "updated_name")).result()
    resultSet.refreshRow()
    assertEquals(resultSet.getString("name"), "updated_name")
  }

  test("getMetaData() should return the correct metadata") {
    val resultSet = initializeResultSet()
    assert(resultSet.getMetaData != null)
  }

  test("findColumn() should return the correct column index") {
    val resultSet = initializeResultSet()
    assertEquals(resultSet.findColumn("id"), 1)
  }

  test("findColumn() throws SQLException for an unknown column") {
    val resultSet = initializeResultSet()
    intercept[SQLException](resultSet.findColumn("does_not_exist"))
  }

  test("getWarnings() should return null") {
    val resultSet = initializeResultSet()
    assert(resultSet.getWarnings == null)
  }

  test("clearWarnings() should not throw an exception") {
    val resultSet = initializeResultSet()
    resultSet.clearWarnings()
  }

  test("getCursorName() should return null") {
    val resultSet = initializeResultSet()
    assert(resultSet.getCursorName == null)
  }

  test("getStatement() should return null") {
    val resultSet = initializeResultSet()
    assert(resultSet.getStatement == null)
  }

  test("unwrap() should return null") {
    val resultSet = initializeResultSet()
    assert(resultSet.unwrap(classOf[MongoDbResultSet]) == null)
  }

  test("isWrapperFor() should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.isWrapperFor(classOf[MongoDbResultSet]))
  }

  test("updateNull should update the value to null") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateNull(1)
    assert(resultSet.getObject(1) == null)
  }

  test("updateBoolean should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateBoolean(3, false)
    assert(!resultSet.getBoolean(3))
  }

  test("updateInt should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateInt(1, 42)
    assertEquals(resultSet.getInt(1), 42)
  }

  test("updateFloat should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateFloat(1, 42.toFloat)
    assertEquals(resultSet.getFloat(1), 42.toFloat)
  }

  test("updateBigDecimal should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateBigDecimal(1, new java.math.BigDecimal(42))
    assertEquals(resultSet.getBigDecimal(1), new java.math.BigDecimal(42))
  }

  test("updateString should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateString(2, "updated_name")
    assertEquals(resultSet.getString(2), "updated_name")
  }

  test("updateDate should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val newDate = Date.valueOf("2021-06-01")
    resultSet.updateDate(4, newDate)
    assertEquals(resultSet.getDate(4), newDate)
  }

  test("updateTime should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val newTime = Time.valueOf("10:15:30")
    resultSet.updateTime(4, newTime)
    assertEquals(resultSet.getTime(4), newTime)
  }

  test("updateTimestamp should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val newTimestamp = new Timestamp(1622505600000L)
    resultSet.updateTimestamp(4, newTimestamp)
    assertEquals(resultSet.getTimestamp(4), newTimestamp)
  }

  test("updateObject should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateObject(1, 99)
    assertEquals(resultSet.getObject(1).asInstanceOf[Int], 99)
  }

  test("rowUpdated should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.rowUpdated())
  }

  test("rowInserted should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.rowInserted())
  }

  test("rowDeleted should return false") {
    val resultSet = initializeResultSet()
    assert(!resultSet.rowDeleted())
  }

  test("getConcurrency should throw SQLFeatureNotSupportedException") {
    val resultSet = initializeResultSet()
    intercept[SQLFeatureNotSupportedException](resultSet.getConcurrency)
    intercept[SQLFeatureNotSupportedException](resultSet.updateAsciiStream(99, null, 1))
    intercept[SQLFeatureNotSupportedException](resultSet.updateAsciiStream("updateAsciiStream", null, 1))
    intercept[SQLFeatureNotSupportedException](resultSet.updateBinaryStream(99, null, 1))
    intercept[SQLFeatureNotSupportedException](resultSet.updateBinaryStream("updateBinaryStream", null, 1))
    intercept[SQLFeatureNotSupportedException](resultSet.updateCharacterStream(99, null, 1))
    intercept[SQLFeatureNotSupportedException](resultSet.updateCharacterStream("updateCharacterStream", null, 1))

  }

  test("null values for not implemented get methods") {
    val resultSet = initializeResultSet()
    assertEquals(resultSet.getUnicodeStream(1), null)
    assertEquals(resultSet.getBinaryStream(1), null)
    assertEquals(resultSet.getUnicodeStream("id"), null)
    assertEquals(resultSet.getBinaryStream("id"), null)
  }

  test("text readers throw for an unknown column and read the value of a known one") {
    val resultSet = initializeResultSet()
    assert(resultSet.next())
    intercept[SQLException](resultSet.getCharacterStream("does_not_exist"))
    intercept[SQLException](resultSet.getAsciiStream("does_not_exist"))
    intercept[SQLException](resultSet.getNString("does_not_exist"))
    intercept[SQLException](resultSet.getClob("does_not_exist"))
    assertEquals(scala.io.Source.fromString("").mkString + { val r = resultSet.getCharacterStream("name"); val sb = new StringBuilder; var c = r.read(); while (c != -1) { sb.append(c.toChar); c = r.read() }; sb.toString }, "test_name")
    assertEquals(new String(resultSet.getAsciiStream("name").readAllBytes()), "test_name")
    assertEquals(resultSet.getNString("name"), "test_name")
    assertEquals(resultSet.getNString(2), "test_name")
    assertEquals(resultSet.getClob("name").getSubString(1, 9), "test_name")
    assertEquals(resultSet.getClob(2).length(), 9L)
  }

  test("text readers return null for a null value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.next()
    assertEquals(resultSet.getCharacterStream("date"), null)
    assertEquals(resultSet.getAsciiStream("date"), null)
    assertEquals(resultSet.getNString("date"), null)
    assertEquals(resultSet.getClob("date"), null)
  }

  test("closing a result set twice is a no-op") {
    val resultSet = initializeResultSet()
    resultSet.close()
    resultSet.close()
    assert(resultSet.isClosed)
  }

}
