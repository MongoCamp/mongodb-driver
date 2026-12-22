package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import java.sql._
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.Calendar
import java.util.TimeZone
import org.joda.time.DateTime
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.model.Updates
import scala.concurrent.duration.Duration

class MongoDbResultSetSuite extends BaseJdbcSuite {

  def initializeResultSet(): ResultSet = {
    val data = List(
      Document("id" -> 1, "name" -> "test_name", "active"    -> true, "date" -> new DateTime("2021-01-01T00:00:00Z").toDate),
      Document("id" -> 2, "name" -> "another_name", "active" -> false)
    )
    // the rows are held in memory: updatable, so the update* getters can be tested without a collection
    new MongoDbResultSet(null, new dev.mongocamp.driver.mongodb.jdbc.resultSet.ListRowSource(data.toVector), 0, List.empty, true)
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
    // getBigDecimal(String, int) is deprecated in JDBC, the test covers the driver implementation
    assertEquals(resultSet.getBigDecimal("id", 1), new java.math.BigDecimal(1).setScale(1)): @annotation.nowarn("cat=deprecation")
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

  test("isAfterLast only after the end") {
    val resultSet = initializeResultSet()
    assert(resultSet.next())
    assert(resultSet.next())
    assert(resultSet.isLast)
    assert(!resultSet.isAfterLast)
    assert(!resultSet.next())
    assert(resultSet.isAfterLast)
  }

  test("scroll methods throw, before the first row, on a row and after the end") {
    val resultSet = initializeResultSet()
    intercept[SQLException](resultSet.absolute(1))
    resultSet.next()
    intercept[SQLException](resultSet.first())
    intercept[SQLException](resultSet.last())
    intercept[SQLException](resultSet.beforeFirst())
    intercept[SQLException](resultSet.afterLast())
    intercept[SQLException](resultSet.absolute(1))
    intercept[SQLException](resultSet.relative(1))
    intercept[SQLException](resultSet.previous())
  }

  test("getBinaryStream returns bytes and null for a null column, getUnicodeStream is not supported") {
    val bytes = scala.Array[Byte](1, 2, 3, 4)
    val data  = List(Document("id" -> 1, "bin" -> new org.bson.BsonBinary(bytes), "nothing" -> org.bson.BsonNull.VALUE))
    val rs    = new MongoDbResultSet(null, data, 0)
    assert(rs.next())
    assertEquals(rs.getBytes("bin").toList, bytes.toList)
    val in = rs.getBinaryStream("bin")
    assert(in != null)
    assertEquals(in.readAllBytes().toList, rs.getBytes("bin").toList)
    assertEquals(rs.getBinaryStream("nothing"), null)
    intercept[SQLFeatureNotSupportedException](rs.getUnicodeStream("bin"))
    intercept[SQLFeatureNotSupportedException](rs.getUnicodeStream(1))
  }

  test("getByte and getShort saturate") {
    def rs(v: Int): ResultSet = {
      val r = new MongoDbResultSet(null, List(Document("v" -> v)), 0)
      assert(r.next())
      r
    }
    assertEquals(rs(300).getByte("v"), 127.toByte)
    assertEquals(rs(-300).getByte("v"), (-128).toByte)
    assertEquals(rs(70000).getShort("v"), 32767.toShort)
    assertEquals(rs(-70000).getShort("v"), (-32768).toShort)
    assertEquals(rs(300).getByte(1), 127.toByte)
  }

  test("getBigDecimal of double 0.1 is 0.1") {
    val r = new MongoDbResultSet(null, List(Document("v" -> 0.1)), 0)
    assert(r.next())
    assertEquals(r.getBigDecimal("v"), new java.math.BigDecimal("0.1"))
    assertEquals(r.getBigDecimal(1), new java.math.BigDecimal("0.1"))
  }

  test("getRow() should return the correct row number") {
    val resultSet = initializeResultSet()
    resultSet.next()
    assertEquals(resultSet.getRow, 1)
  }

  test("setFetchDirection accepts FETCH_FORWARD and rejects other directions") {
    val resultSet = initializeResultSet()
    resultSet.setFetchDirection(ResultSet.FETCH_FORWARD)
    intercept[SQLException](resultSet.setFetchDirection(ResultSet.FETCH_REVERSE))
  }

  test("getURL throws SQLException for a value that is not a URL") {
    val resultSet = initializeResultSet()
    resultSet.next()
    intercept[SQLException](resultSet.getURL("name"))
    intercept[SQLException](resultSet.getURL(2))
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

  test("updating a nested path label below a scalar or an array throws SQLException and keeps the value") {
    // a projection drops scalars below a nested path, so only a row with the whole field (select *) can hold a scalar or an array there
    def resultSet(address: org.bson.BsonValue): MongoDbResultSet = {
      val data = List(Document("id" -> 1, "address" -> address))
      val rs   = new MongoDbResultSet(null, new dev.mongocamp.driver.mongodb.jdbc.resultSet.ListRowSource(data.toVector), 0, List("id", "address.city"), true)
      assert(rs.next())
      rs
    }
    val scalar = resultSet(new org.bson.BsonString("unknown"))
    assert(intercept[SQLException](scalar.updateString("address.city", "Graz")).getMessage.contains("is not a document"))
    assertEquals(scalar.getDocument("address").asString().getValue, "unknown")
    // the rejected update left the row unchanged: the label does not read the rejected value
    assertNotEquals(scala.util.Try(scalar.getString("address.city")).toOption, Some("Graz"))
    val array = resultSet(new org.bson.BsonArray(java.util.List.of(new org.bson.BsonInt32(1), new org.bson.BsonInt32(2))))
    assert(intercept[SQLException](array.updateString("address.city", "Graz")).getMessage.contains("is not a document"))
    assert(array.getDocument("address").isArray)
    assertNotEquals(scala.util.Try(array.getString("address.city")).toOption, Some("Graz"))
  }

  test("updateString() should update the value") {
    val resultSet = initializeResultSet()
    resultSet.next()
    resultSet.updateString("name", "updated_name")
    assertEquals(resultSet.getString("name"), "updated_name")
  }

  test("insertRow() should insert a new row") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name, age from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.moveToInsertRow()
      resultSet.updateString("name", "new_name")
      resultSet.updateInt("age", 3)
      resultSet.insertRow()
      resultSet.moveToCurrentRow()
      assertEquals(updateDao().count().result(), 3L)
      val inserted = updateDao().find("name", "new_name").result()
      assertEquals(inserted("age").asNumber().intValue(), 3)
      assert(!inserted.contains("city"), inserted.toString)
      // the current row is untouched
      assertEquals(resultSet.getString("name"), "a")
    }
  }

  test("insertRow with _id selected uses only the insert row values and lets the server generate the _id") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.moveToInsertRow()
      resultSet.updateString("name", "generated")
      resultSet.insertRow()
      resultSet.updateString("name", "generated2")
      resultSet.insertRow()
      resultSet.moveToCurrentRow()
      assertEquals(updateDao().count().result(), 4L)
      val ids = updateDao().find().resultList().map(_("_id")).toSet
      assertEquals(ids.size, 4)
    }
  }

  test("insertRow with an explicit duplicate _id on the insert row throws a SQLException") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.moveToInsertRow()
      resultSet.updateInt("_id", 1)
      intercept[SQLException](resultSet.insertRow())
    }
  }

  test("updateRow, deleteRow and refreshRow throw on the insert row") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.moveToInsertRow()
      intercept[SQLException](resultSet.updateRow())
      intercept[SQLException](resultSet.deleteRow())
      intercept[SQLException](resultSet.refreshRow())
      resultSet.moveToCurrentRow()
      assertEquals(resultSet.getString("name"), "a")
    }
  }

  test("the getters of the insert row return the values set with update*, a column that was not set is NULL") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name, age from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.moveToInsertRow()
      assertEquals(resultSet.getString("name"), null)
      assert(resultSet.wasNull())
      resultSet.updateString("name", "typed")
      resultSet.updateInt("age", 7)
      assertEquals(resultSet.getString("name"), "typed")
      assertEquals(resultSet.getInt("age"), 7)
      assertEquals(resultSet.getString(2), "typed")
      assert(!resultSet.wasNull())
      assertEquals(resultSet.getObject("_id"), null)
      assert(resultSet.wasNull())
      resultSet.moveToCurrentRow()
      assertEquals(resultSet.getString("name"), "a")
    }
  }

  test("cancelRowUpdates throws on the insert row") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.moveToInsertRow()
      resultSet.updateString("name", "x")
      intercept[SQLException](resultSet.cancelRowUpdates())
      resultSet.moveToCurrentRow()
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
    // getDocument is the row as selected (the refreshed values of the selected columns), not the whole stored document
    val selected = resultSet.asInstanceOf[MongoDbResultSet].getDocument
    assertEquals(selected.keys.toSet, Set("_id", "id", "name", "age"))
    selected.keys.foreach(
      k => assertEquals(selected(k), document(k), k)
    )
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

  test("unwrap() should return the result set") {
    val resultSet = initializeResultSet()
    assert(resultSet.unwrap(classOf[MongoDbResultSet]) eq resultSet)
  }

  test("isWrapperFor() should be true for the result set and false for others") {
    val resultSet = initializeResultSet()
    assert(resultSet.isWrapperFor(classOf[MongoDbResultSet]))
    assert(!resultSet.isWrapperFor(classOf[String]))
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

  test("getConcurrency reports the updatable flag, the stream updates reject an unknown column with SQLException") {
    val resultSet = initializeResultSet()
    assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_UPDATABLE)
    def bytes = new java.io.ByteArrayInputStream("a".getBytes)
    def chars = new java.io.StringReader("a")
    intercept[SQLException](resultSet.updateAsciiStream(99, bytes, 1))
    intercept[SQLException](resultSet.updateAsciiStream("does_not_exist", bytes, 1))
    intercept[SQLException](resultSet.updateBinaryStream(99, bytes, 1))
    intercept[SQLException](resultSet.updateBinaryStream("does_not_exist", bytes, 1))
    intercept[SQLException](resultSet.updateCharacterStream(99, chars, 1))
    intercept[SQLException](resultSet.updateCharacterStream("does_not_exist", chars, 1))
  }

  test("updateCharacterStream with a length reads only that many chars of the reader") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val reader = new java.io.StringReader("abcdefghij")
    resultSet.updateCharacterStream("name", reader, 4L)
    assertEquals(resultSet.getString("name"), "abcd")
    val rest = new scala.Array[Char](10)
    val n    = reader.read(rest)
    assertEquals(new String(rest, 0, n), "efghij")
    // without a length the whole reader is stored
    resultSet.updateCharacterStream("name", new java.io.StringReader("abcdefghij"))
    assertEquals(resultSet.getString("name"), "abcdefghij")
  }

  test("close() releases the update state and later calls throw SQLException") {
    val resultSet = initializeResultSet().asInstanceOf[MongoDbResultSet]
    resultSet.next()
    resultSet.updateString("name", "changed")
    assert(resultSet.holdsUpdateState)
    resultSet.close()
    assert(resultSet.isClosed)
    assert(!resultSet.holdsUpdateState)
    intercept[SQLException](resultSet.getString("name"))
    intercept[SQLException](resultSet.updateString("name", "again"))
    intercept[SQLException](resultSet.cancelRowUpdates())
    intercept[SQLException](resultSet.moveToInsertRow())
    intercept[SQLException](resultSet.next())
    // a repeated close is harmless
    resultSet.close()
  }

  test("close() releases the insert row state") {
    val resultSet = initializeResultSet().asInstanceOf[MongoDbResultSet]
    resultSet.moveToInsertRow()
    resultSet.updateString("name", "new")
    assert(resultSet.holdsUpdateState)
    resultSet.close()
    assert(!resultSet.holdsUpdateState)
  }

  // a reader that returns only a few chars per read
  private class TrickleReader(text: String, perRead: Int) extends java.io.Reader {
    private var pos                                                       = 0
    override def read(buffer: scala.Array[Char], off: Int, len: Int): Int =
      if (pos >= text.length) -1
      else {
        val n = math.min(math.min(perRead, len), text.length - pos)
        text.getChars(pos, pos + n, buffer, off)
        pos += n
        n
      }
    override def close(): Unit = ()
    def rest: String           = text.substring(pos)
  }

  test("updateCharacterStream reads a reader that returns few chars per read up to the length") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val reader = new TrickleReader("abcdefghij", 2)
    resultSet.updateCharacterStream("name", reader, 5L)
    assertEquals(resultSet.getString("name"), "abcde")
    assertEquals(reader.rest, "fghij")
    val single = new TrickleReader("abcdefghij", 1)
    resultSet.updateCharacterStream("name", single, 3L)
    assertEquals(resultSet.getString("name"), "abc")
    assertEquals(single.rest, "defghij")
  }

  test("updateCharacterStream with a length over several buffers reads exactly that length") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val text = (0 until 20000)
      .map(
        i => ('a' + i % 26).toChar
      )
      .mkString
    val reader = new TrickleReader(text, 3000)
    resultSet.updateCharacterStream("name", reader, 17000L)
    assertEquals(resultSet.getString("name"), text.substring(0, 17000))
    assertEquals(reader.rest, text.substring(17000))
    val whole = new java.io.StringReader(text)
    resultSet.updateCharacterStream("name", whole, 10000L)
    assertEquals(resultSet.getString("name").length, 10000)
    assertEquals(whole.read(), text.charAt(10000).toInt)
  }

  test("updateCharacterStream with length 0 stores an empty string and leaves the reader untouched") {
    val resultSet = initializeResultSet()
    resultSet.next()
    val reader = new java.io.StringReader("abc")
    resultSet.updateCharacterStream("name", reader, 0L)
    assertEquals(resultSet.getString("name"), "")
    assertEquals(reader.read(), 'a'.toInt)
  }

  test("getUnicodeStream is not supported and getBinaryStream follows getBytes") {
    val resultSet = initializeResultSet()
    resultSet.next()
    // getUnicodeStream is deprecated in JDBC, the test covers the driver implementation
    intercept[SQLFeatureNotSupportedException](resultSet.getUnicodeStream(1)): @annotation.nowarn("cat=deprecation")
    intercept[SQLFeatureNotSupportedException](resultSet.getUnicodeStream("id")): @annotation.nowarn("cat=deprecation")
    // getBinaryStream follows getBytes: the text "test_name" is no byte list, a missing value is null
    intercept[SQLException](resultSet.getBytes("name"))
    intercept[SQLException](resultSet.getBinaryStream("name"))
    // a byte outside the range is no byte either
    val outOfRange = new MongoDbResultSet(null, List(Document("v" -> "[300]")), 0)
    assert(outOfRange.next())
    val e = intercept[SQLException](outOfRange.getBytes("v"))
    assert(e.getCause.isInstanceOf[NumberFormatException])
    intercept[SQLException](outOfRange.getBinaryStream("v"))
  }

  test("getByte and getShort saturate every numeric type, by index and label, and read null as 0") {
    import org.bson.{ BsonDecimal128, BsonDocument, BsonDouble, BsonInt32, BsonInt64, BsonNull, BsonString, BsonValue }
    def rs(v: BsonValue): MongoDbResultSet = {
      val bson = new BsonDocument()
      bson.put("v", v)
      val r = new MongoDbResultSet(null, List(Document(bson)), 0)
      assert(r.next())
      r
    }
    val big = new BsonInt64(5000000000L)
    assertEquals(rs(big).getByte("v"), 127.toByte)
    assertEquals(rs(big).getShort(1), 32767.toShort)
    assertEquals(rs(new BsonInt64(-5000000000L)).getByte(1), (-128).toByte)
    assertEquals(rs(new BsonInt64(-5000000000L)).getShort("v"), (-32768).toShort)
    assertEquals(rs(new BsonDouble(1e10)).getByte("v"), 127.toByte)
    assertEquals(rs(new BsonDouble(-1e10)).getShort("v"), (-32768).toShort)
    val dec = new BsonDecimal128(org.bson.types.Decimal128.parse("99999999999999999999"))
    assertEquals(rs(dec).getByte("v"), 127.toByte)
    assertEquals(rs(dec).getShort(1), 32767.toShort)
    assertEquals(rs(new BsonString("70000")).getShort("v"), 32767.toShort)
    assertEquals(rs(new BsonString("-300")).getByte("v"), (-128).toByte)
    assertEquals(rs(new BsonInt32(12)).getShort(1), 12.toShort)
    val nullRs = rs(BsonNull.VALUE)
    assertEquals(nullRs.getByte("v"), 0.toByte)
    assert(nullRs.wasNull())
    assertEquals(nullRs.getShort(1), 0.toShort)
    assert(nullRs.wasNull())
  }

  test("getBigDecimal of a double has scale 0 for integral values and the shortest form otherwise") {
    def bd(d: Double): java.math.BigDecimal = {
      val r = new MongoDbResultSet(null, List(Document("v" -> d)), 0)
      assert(r.next())
      r.getBigDecimal("v")
    }
    assertEquals(bd(10.0), new java.math.BigDecimal("10.0"))
    assertEquals(bd(1e7).toPlainString, "10000000")
    assertEquals(bd(1e7).scale, 0)
    assertEquals(bd(0.1), new java.math.BigDecimal("0.1"))
  }

  test("getObject as BigDecimal of a double is the same value as getBigDecimal") {
    def read(d: Double): (java.math.BigDecimal, java.math.BigDecimal) = {
      val r = new MongoDbResultSet(null, List(Document("v" -> d)), 0)
      assert(r.next())
      (r.getObject("v", classOf[java.math.BigDecimal]), r.getBigDecimal("v"))
    }
    List(1e7, 10.0, 0.1, -2.5).foreach {
      d =>
        val (viaObject, viaGetter) = read(d)
        assertEquals(viaObject, viaGetter)
        assertEquals(viaObject.scale, viaGetter.scale)
    }
    assertEquals(read(1e7)._1.toPlainString, "10000000")
  }

  test("text readers throw for an unknown column and read the value of a known one") {
    val resultSet = initializeResultSet()
    assert(resultSet.next())
    intercept[SQLException](resultSet.getCharacterStream("does_not_exist"))
    intercept[SQLException](resultSet.getAsciiStream("does_not_exist"))
    intercept[SQLException](resultSet.getNString("does_not_exist"))
    intercept[SQLException](resultSet.getClob("does_not_exist"))
    assertEquals(
      scala.io.Source.fromString("").mkString + {
        val r = resultSet.getCharacterStream("name"); val sb = new StringBuilder; var c = r.read(); while (c != -1) { sb.append(c.toChar); c = r.read() };
        sb.toString
      },
      "test_name"
    )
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

  private def positions(resultSet: ResultSet): List[Any] =
    List(resultSet.isBeforeFirst, resultSet.isFirst, resultSet.isLast, resultSet.isAfterLast, resultSet.getRow)

  private def rowsOf(count: Int): MongoDbResultSet =
    new MongoDbResultSet(
      null,
      (1 to count)
        .map(
          i => Document("id" -> i)
        )
        .toList,
      0
    )

  test("positions for 0 rows are all false") {
    val rs = rowsOf(0)
    assertEquals(positions(rs), List(false, false, false, false, 0))
    assert(!rs.next())
    assertEquals(positions(rs), List(false, false, false, false, 0))
  }

  test("positions for 1 row") {
    val rs = rowsOf(1)
    assertEquals(positions(rs), List(true, false, false, false, 0))
    assert(rs.next())
    assertEquals(positions(rs), List(false, true, true, false, 1))
    assert(!rs.next())
    assertEquals(positions(rs), List(false, false, false, true, 0))
  }

  test("positions for 2 rows") {
    val rs = rowsOf(2)
    assertEquals(positions(rs), List(true, false, false, false, 0))
    assert(rs.next())
    assertEquals(positions(rs), List(false, true, false, false, 1))
    assert(rs.next())
    assertEquals(positions(rs), List(false, false, true, false, 2))
    assert(!rs.next())
    assertEquals(positions(rs), List(false, false, false, true, 0))
  }

  test("characterization: metadata of heterogeneous rows is the union of keys, the first present value decides the type") {
    val data = List(Document("a" -> 1), Document("b" -> "x", "a" -> "late"), Document("c" -> true, "b" -> 2))
    val md   = new MongoDbResultSet(null, data, 0).getMetaData
    assertEquals(md.getColumnCount, 3)
    assertEquals((1 to 3).map(md.getColumnLabel).toList, List("a", "b", "c"))
    assertEquals((1 to 3).map(md.getColumnType).toList, List(Types.INTEGER, Types.VARCHAR, Types.BOOLEAN))
  }

  private def nestedResultSet(): MongoDbResultSet = {
    val data = List(Document("id" -> 1, "address" -> Document("city" -> "Berlin", "zip" -> 12345)))
    new MongoDbResultSet(null, data, 0, List("id", "address.city", "address.zip"))
  }

  test("a path into a field of the row resolves in a fully loaded result, an unknown path throws") {
    val data = List(Document("id" -> 1, "address" -> Document("city" -> "Berlin", "zip" -> 12345)))
    val rs   = new MongoDbResultSet(null, data, 0, List("id", "address"))
    assert(rs.next())
    assertEquals(rs.getLong("address.zip"), 12345L)
    assertEquals(rs.getString("address.city"), "Berlin")
    intercept[SQLException](rs.getString("address.nope"))
    intercept[SQLException](rs.getString("other.zip"))
  }

  test("characterization: nested path labels are readable by label and not part of the written row") {
    val rs = nestedResultSet()
    assert(rs.next())
    assertEquals(rs.getString("address.city"), "Berlin")
    assertEquals(rs.getInt("address.zip"), 12345)
    assert(!rs.getDocument.contains("address.city"))
    assert(!rs.getDocument.contains("address.zip"))
  }

  test("characterization: getColumnType and getColumnClassName of a nested path label come from the resolved value") {
    val md = nestedResultSet().getMetaData
    assertEquals(md.getColumnLabel(2), "address.city")
    assertEquals(md.getColumnType(2), Types.VARCHAR)
    assertEquals(md.getColumnClassName(2), classOf[java.lang.String].getName)
    assertEquals(md.getColumnType(3), Types.INTEGER)
    assertEquals(md.getColumnClassName(3), classOf[java.lang.Integer].getName)
  }

  test("next() and getInt over 200000 in-memory rows read through an index free source") {
    val rs  = rowsOf(200000)
    var sum = 0L
    while (rs.next()) sum += rs.getInt("id")
    assertEquals(sum, 200000L * 200001L / 2)
  }

  test("getMetaData returns the same instance on every call") {
    val rs = initializeResultSet()
    assert(rs.getMetaData eq rs.getMetaData)
  }

  test("nested path labels copy each row once, not once per label") {
    val data = (1 to 1000)
      .map(
        i => Document("id" -> i, "a" -> Document("x" -> 1, "y" -> 2, "z" -> 3))
      )
      .toList
    val rs = new MongoDbResultSet(null, data, 0, List("a.x", "a.y", "a.z"))
    while (rs.next())
      assertEquals(rs.getInt("a.z"), 3)
    assertEquals(rs.nestedRowCopies, 1000)
  }

  test("updateObject on the last row does not throw") {
    val rs = initializeResultSet()
    assert(rs.next())
    assert(rs.next())
    rs.updateObject("name", "x")
    assertEquals(rs.getString("name"), "x")
  }

  test("fetched counts the rows loaded by the source, not the rows read") {
    val rs = rowsOf(3)
    assertEquals(rs.fetched, 3)
    rs.next()
    assertEquals(rs.fetched, 3)
  }

  test("the metadata takes a nested label from the first row in order, also if a later row holds it as a literal dotted key") {
    val data = List(Document("a" -> Document("x" -> "first")), Document("a.x" -> 5))
    val md   = new MongoDbResultSet(null, data, 0, List("a.x")).getMetaData
    assertEquals(md.getColumnType(1), Types.VARCHAR)
    val reverse = List(Document("a.x" -> 5), Document("a" -> Document("x" -> "later")))
    assertEquals(new MongoDbResultSet(null, reverse, 0, List("a.x")).getMetaData.getColumnType(1), Types.INTEGER)
  }

  test("the metadata resolves a nested label from the first row that has it") {
    val data = List(Document("id" -> 1), Document("id" -> 2, "a" -> Document("x" -> "late")), Document("id" -> 3, "a" -> Document("x" -> 5)))
    val md   = new MongoDbResultSet(null, data, 0, List("id", "a.x")).getMetaData
    assertEquals(md.getColumnType(2), Types.VARCHAR)
  }

  private def countingSource(onClose: () => Unit): resultSet.RowSource = new resultSet.RowSource {
    override def hasNext: Boolean                 = false
    override def next(): Document                 = throw new NoSuchElementException
    override def close(): Unit                    = onClose()
    override def fetched: Int                     = 0
    override def metadataRows: Iterable[Document] = Vector(Document("a" -> 1))
  }

  test("close() closes the row source once, also when called twice") {
    var closed = 0
    val rs     = new MongoDbResultSet(
      null,
      countingSource(
        () => closed += 1
      ),
      0,
      List.empty
    )
    rs.close()
    rs.close()
    assertEquals(closed, 1)
    assert(rs.isClosed)
  }

  test("close() closes the result set although the source throws") {
    var closed = 0
    val rs     = new MongoDbResultSet(
      null,
      countingSource(
        () => { closed += 1; throw new IllegalStateException("source") }
      ),
      0,
      List.empty
    )
    intercept[IllegalStateException](rs.close())
    assert(rs.isClosed)
    rs.close()
    assertEquals(closed, 1)
  }

  test("close() called concurrently closes the row source once") {
    val closed = new java.util.concurrent.atomic.AtomicInteger(0)
    val rs     = new MongoDbResultSet(
      null,
      countingSource(
        () => { Thread.sleep(20); closed.incrementAndGet() }
      ),
      0,
      List.empty
    )
    val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
    try {
      val tasks = (1 to 8).map(
        _ => pool.submit(new Runnable { override def run(): Unit = rs.close() })
      )
      tasks.foreach(_.get())
    }
    finally pool.shutdown()
    assertEquals(closed.get(), 1)
  }

  test("SELECT * and t.* list the columns and the values in document order (more than four fields)") {
    val statement = connection.createStatement()
    try {
      statement.executeUpdate("drop table orderColumnsTest")
      statement.executeUpdate("insert into orderColumnsTest (f1, f2, f3, f4, f5, f6, f7) values (1, 2, 3, 4, 5, 6, 7)")
      statement.executeUpdate("insert into orderColumnsTest (f1, f2, f3, f4, f5, f6, f7, late) values (1, 2, 3, 4, 5, 6, 7, 8)")
      List("select * from orderColumnsTest", "select t.* from orderColumnsTest t").foreach(
        sql => {
          val rs = statement.executeQuery(sql).asInstanceOf[MongoDbResultSet]
          try {
            assert(rs.next(), sql)
            val md      = rs.getMetaData
            val inOrder = rs.getDocument.iterator.map(_._1).toList
            // the metadata is the union of all rows, also after partial iteration
            assertEquals((1 to md.getColumnCount).map(md.getColumnLabel).toList, inOrder :+ "late", sql)
            inOrder.zipWithIndex.foreach {
              case (label, position) =>
                assertEquals(rs.getObject(position + 1), rs.getObject(label), s"$sql $label")
            }
            assertEquals(rs.getInt(inOrder.indexOf("f7") + 1), 7)
          }
          finally rs.close()
        }
      )
    }
    finally {
      statement.executeUpdate("drop table orderColumnsTest")
      statement.close()
    }
  }

  private def typesDao = connection.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.dao("jdbc_regression_types")

  private def typesResultSet(): ResultSet = {
    val dao = typesDao
    dao.drop().result()
    dao.insertOne(Document("i" -> 5, "l" -> 7L, "s" -> "abc", "d" -> new DateTime("2021-01-01T00:00:00Z").toDate)).result()
    val rs = connection.createStatement().executeQuery("SELECT i, l, s, d FROM jdbc_regression_types")
    assert(rs.next())
    rs
  }

  test("getObject with a class converts numbers, strings and dates") {
    try {
      val rs = typesResultSet()
      assertEquals(rs.getObject(1, classOf[java.lang.Long]), java.lang.Long.valueOf(5L))
      assertEquals(rs.getObject(2, classOf[java.lang.Integer]), java.lang.Integer.valueOf(7))
      assertEquals(rs.getObject(1, classOf[String]), "5")
      assert(rs.getObject(4, classOf[java.time.LocalDateTime]).isInstanceOf[java.time.LocalDateTime])
      assert(rs.getObject(4, classOf[java.time.Instant]).isInstanceOf[java.time.Instant])
      assert(rs.getObject(4, classOf[java.sql.Timestamp]).isInstanceOf[java.sql.Timestamp])
    }
    finally typesDao.drop().result()
  }

  test("getObject by label with a class converts numbers, strings and dates") {
    try {
      val rs = typesResultSet()
      assertEquals(rs.getObject("i", classOf[java.lang.Long]), java.lang.Long.valueOf(5L))
      assertEquals(rs.getObject("l", classOf[java.lang.Integer]), java.lang.Integer.valueOf(7))
      assertEquals(rs.getObject("i", classOf[String]), "5")
      assert(rs.getObject("d", classOf[java.time.LocalDateTime]).isInstanceOf[java.time.LocalDateTime])
      assert(rs.getObject("d", classOf[java.time.Instant]).isInstanceOf[java.time.Instant])
      assert(rs.getObject("d", classOf[java.sql.Timestamp]).isInstanceOf[java.sql.Timestamp])
    }
    finally typesDao.drop().result()
  }

  test("getObject with an impossible conversion throws a SQLException") {
    try {
      val rs = typesResultSet()
      intercept[SQLException](rs.getObject(3, classOf[java.lang.Long]))
      intercept[SQLException](rs.getObject("s", classOf[java.lang.Long]))
    }
    finally typesDao.drop().result()
  }

  test("insertRow outside the insert row throws a SQLException") {
    val rs = connection.createStatement().executeQuery("select _id, id, name, age from people order by id asc")
    assert(rs.next())
    intercept[SQLException](rs.insertRow())
  }

  test("metadata of an empty SELECT * result does not throw") {
    val rs = connection.createStatement().executeQuery("SELECT * FROM people WHERE id = -999999")
    assert(!rs.next())
    assert(rs.getMetaData.getColumnCount >= 0)
  }

  test("metadata of an empty result with an explicit column list has those columns") {
    val rs = connection.createStatement().executeQuery("SELECT id, name FROM people WHERE id = -999999")
    val md = rs.getMetaData
    assertEquals(md.getColumnCount, 2)
    assertEquals(md.getColumnLabel(1), "id")
    assertEquals(md.getColumnLabel(2), "name")
  }

  test("metadata of empty DatabaseMetaData result sets is usable") {
    val dbmd   = connection.getMetaData
    val tables = dbmd.getTables(null, null, "no_such_table_xyz%", null)
    assert(!tables.next())
    assertEquals(tables.getMetaData.getColumnCount, 10)
    val columns = dbmd.getColumns(null, null, "no_such_table_xyz", "%")
    assert(!columns.next())
    // the 24 columns of the javadoc and the legacy SCOPE_CATLOG
    assertEquals(columns.getMetaData.getColumnCount, 25)
  }

  test("getObject accepts primitive classes and converts a document column to JSON text") {
    val dao = typesDao
    try {
      dao.drop().result()
      dao.insertOne(Document("i" -> 5, "doc" -> Document("a" -> 1))).result()
      val rs = connection.createStatement().executeQuery("SELECT i, doc FROM jdbc_regression_types")
      assert(rs.next())
      assertEquals[Any, Any](rs.getObject(1, classOf[Long]), java.lang.Long.valueOf(5L))
      assertEquals[Any, Any](rs.getObject("i", classOf[Int]), java.lang.Integer.valueOf(5))
      val text = rs.getObject("doc", classOf[String])
      assert(text.contains("\"a\""), text)
    }
    finally dao.drop().result()
  }

  private def ownConnection(): Connection =
    java.sql.DriverManager.getConnection(dev.mongocamp.driver.mongodb.test.TestServer.jdbcUrl, new java.util.Properties())

  test("getters before next() and after the last row throw a SQLException") {
    val own = ownConnection()
    try {
      val rs = own.createStatement().executeQuery("SELECT name FROM people WHERE id = 1")
      intercept[SQLException](rs.getString(1))
      intercept[SQLException](rs.getObject("name"))
      assert(rs.next())
      assert(rs.getString(1) != null)
      assert(!rs.next())
      intercept[SQLException](rs.getString(1))
      intercept[SQLException](rs.getObject("name"))
    }
    finally own.close()
  }

  test("refreshRow without a current row throws a SQLException") {
    val rs = initializeResultSet()
    intercept[SQLException](rs.refreshRow())
  }

  test("getStatement returns the statement that produced the result set") {
    val own = ownConnection()
    try {
      val st = own.createStatement()
      val rs = st.executeQuery("SELECT * FROM people WHERE id = 1")
      assert(rs.getStatement eq st)
      val ps = own.prepareStatement("SELECT * FROM people WHERE id = ?")
      ps.setInt(1, 1)
      val prs = ps.executeQuery()
      assert(prs.getStatement eq ps)
    }
    finally own.close()
  }

  private val updateCollection = "jdbc_rs_update"
  private val otherCollection  = "jdbc_rs_update_other"

  private def updateDao(name: String = updateCollection) = connection.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.dao(name)

  private def withUpdateDocs(test: => Unit): Unit = {
    updateDao().deleteMany(Document()).result()
    updateDao(otherCollection).deleteMany(Document()).result()
    updateDao().insertOne(Document("_id" -> 1, "name" -> "a", "age" -> 30, "city" -> "x")).result()
    updateDao().insertOne(Document("_id" -> 2, "name" -> "a", "age" -> 40, "city" -> "y")).result()
    updateDao(otherCollection).insertOne(Document("_id" -> 1, "title" -> "t")).result()
    try test
    finally {
      updateDao().deleteMany(Document()).result()
      updateDao(otherCollection).deleteMany(Document()).result()
    }
  }

  test("updateRow keeps unselected fields") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.updateString("name", "b")
      resultSet.updateRow()
      val stored = updateDao().find("_id", 1).result()
      assertEquals(stored("name").asString().getValue, "b")
      assertEquals(stored("age").asNumber().intValue(), 30)
      assertEquals(stored("city").asString().getValue, "x")
    }
  }

  test("updateRow only sets changed columns") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name, age from $updateCollection where _id = 1")
      assert(resultSet.next())
      // concurrent change of the other selected column between select and updateRow
      updateDao().updateOne(Map("_id" -> 1), Updates.set("age", 99)).result()
      resultSet.updateString("name", "b")
      resultSet.updateRow()
      val stored = updateDao().find("_id", 1).result()
      assertEquals(stored("name").asString().getValue, "b")
      assertEquals(stored("age").asNumber().intValue(), 99)
    }
  }

  test("GROUP BY row is not updatable") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select name, count(*) as cnt from $updateCollection group by name")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(resultSet.next())
      intercept[SQLException](resultSet.updateString("name", "b"))
      intercept[SQLException](resultSet.updateRow())
      intercept[SQLException](resultSet.deleteRow())
      assertEquals(updateDao().count().result(), 2L)
    }
  }

  test("JOIN row is not updatable") {
    withUpdateDocs {
      val resultSet = connection
        .createStatement()
        .executeQuery(s"select a._id, a.name, b.title from $updateCollection a join $otherCollection b on a._id = b._id")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(resultSet.next())
      intercept[SQLException](resultSet.updateString("name", "b"))
      intercept[SQLException](resultSet.updateRow())
      intercept[SQLException](resultSet.deleteRow())
      assertEquals(updateDao().count().result(), 2L)
    }
  }

  test("aggregate and DISTINCT results are not updatable") {
    withUpdateDocs {
      val aggregate = connection.createStatement().executeQuery(s"select count(*) as cnt from $updateCollection")
      assertEquals(aggregate.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      val distinct = connection.createStatement().executeQuery(s"select distinct name from $updateCollection")
      assertEquals(distinct.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(distinct.next())
      intercept[SQLException](distinct.deleteRow())
    }
  }

  test("aliased _id is not deletable") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select name as _id from $updateCollection")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(resultSet.next())
      intercept[SQLException](resultSet.deleteRow())
      assertEquals(updateDao().count().result(), 2L)
    }
  }

  test("update before next throws SQLException") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      intercept[SQLException](resultSet.updateString("name", "b"))
      intercept[SQLException](resultSet.updateRow())
    }
  }

  test("metadata result set is not updatable") {
    val resultSet = connection.getMetaData.getTables(null, null, "%", null)
    assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
    resultSet.next()
    intercept[SQLException](resultSet.updateRow())
  }

  test("updatable select reports CONCUR_UPDATABLE") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_UPDATABLE)
    }
  }

  test("single table alias select stays updatable") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select p.name from $updateCollection p")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_UPDATABLE)
    }
  }

  test("updateRow through a quoted dotted alias writes the field of the document") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select \"a.b\"._id, \"a.b\".name as x from $updateCollection \"a.b\" where \"a.b\"._id = 1")
      assert(resultSet.next())
      resultSet.updateString("x", "b")
      resultSet.updateRow()
      assertEquals(updateDao().find("_id", 1).result()("name").asString().getValue, "b")
      assertEquals(updateDao().find("_id", 2).result()("name").asString().getValue, "a")
    }
  }

  test("updateRow of an unquoted a.b.name with the alias a.b writes the field name, the same it reads") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, a.b.name as x from $updateCollection \"a.b\" where _id = 1")
      assert(resultSet.next())
      assertEquals(resultSet.getString("x"), "a")
      resultSet.updateString("x", "v")
      resultSet.updateRow()
      val stored = updateDao().find("_id", 1).result()
      assertEquals(stored("name").asString().getValue, "v")
      assert(!stored.keys.exists(_ == "a"))
    }
  }

  test("updateRow strips an alias written in another case") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, P.name from $updateCollection p where _id = 1")
      assert(resultSet.next())
      resultSet.updateString("name", "b")
      resultSet.updateRow()
      val stored = updateDao().find("_id", 1).result()
      assertEquals(stored("name").asString().getValue, "b")
      assert(!stored.keys.exists(_ == "P"))
    }
  }

  test("an update of _id is rejected and the row stays addressed by its original _id") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      intercept[SQLException](resultSet.updateInt("_id", 2))
      resultSet.deleteRow()
      assertEquals(updateDao().find("_id", 1).resultOption(), None)
      assertEquals(updateDao().count().result(), 1L)
      assert(updateDao().find("_id", 2).resultOption().isDefined)
    }
  }

  test("a nested _id labelled _id is not updatable") {
    withUpdateDocs {
      updateDao().insertOne(Document("_id" -> 3, "name" -> "n", "x" -> Document("_id" -> 7))).result()
      val resultSet = connection.createStatement().executeQuery(s"select x._id as _id from $updateCollection")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(resultSet.next())
      intercept[SQLException](resultSet.deleteRow())
      assertEquals(updateDao().count().result(), 3L)
    }
  }

  test("a HAVING query is not updatable") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select name, count(*) as cnt from $updateCollection group by name having count(*) > 0")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      // HAVING without GROUP BY only allows aggregate select items, which are already read-only, so the HAVING check is defensive
      val withoutGroup = connection.createStatement().executeQuery(s"select count(*) as cnt from $updateCollection having count(*) > 0")
      assertEquals(withoutGroup.getConcurrency, ResultSet.CONCUR_READ_ONLY)
    }
  }

  test("an aliased column updates its source field") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name as n from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.updateString("n", "z")
      resultSet.updateRow()
      val stored = updateDao().find("_id", 1).result()
      assertEquals(stored("name").asString().getValue, "z")
      assert(!stored.contains("n"), stored.toString)
      assertEquals(resultSet.getString("n"), "z")
      // getDocument is the row as selected: keyed by the label, with the new value and without the source field
      assertEquals(resultSet.asInstanceOf[MongoDbResultSet].getDocument("n").asString().getValue, "z")
      assert(!resultSet.asInstanceOf[MongoDbResultSet].getDocument.contains("name"))
    }
  }

  test("an expression column and an unknown label cannot be updated") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, age + 1 as nxt from $updateCollection where _id = 1")
      assert(resultSet.next())
      intercept[SQLException](resultSet.updateInt("nxt", 5))
      intercept[SQLException](resultSet.updateString("nope", "x"))
      resultSet.updateRow()
      val stored = updateDao().find("_id", 1).result()
      assert(!stored.contains("nxt") && !stored.contains("nope"), stored.toString)
    }
  }

  test("a column aliased with the name of a field that * brings later is not updatable") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select name as age, * from $updateCollection where _id = 1")
      assert(resultSet.next())
      intercept[SQLException](resultSet.updateInt("age", 99))
      resultSet.updateString("city", "z")
      resultSet.updateRow()
      val stored = updateDao().find("_id", 1).result()
      assertEquals(stored("name").asString().getValue, "a")
      assertEquals(stored("age").asNumber().intValue(), 30)
      assertEquals(stored("city").asString().getValue, "z")
    }
  }

  test("insertRow writes the values of the insert row, an alias label is written to its source field") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select name as n from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.moveToInsertRow()
      resultSet.updateString("n", "inserted")
      resultSet.insertRow()
      assertEquals(updateDao().count().result(), 3L)
      val inserted = updateDao().find("name", "inserted").result()
      assertEquals(inserted("name").asString().getValue, "inserted")
      assert(!inserted.contains("n"), inserted.toString)
    }
  }

  test("cancelRowUpdates restores the row and drops the changes") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      resultSet.updateString("name", "b")
      assertEquals(resultSet.getString("name"), "b")
      resultSet.cancelRowUpdates()
      assertEquals(resultSet.getString("name"), "a")
      resultSet.updateRow()
      assertEquals(updateDao().find("_id", 1).result()("name").asString().getValue, "a")
    }
  }

  test("deleteRow deletes the current document of the collection") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 2")
      assert(resultSet.next())
      resultSet.deleteRow()
      assertEquals(updateDao().find("_id", 2).resultOption(), None)
      assert(updateDao().find("_id", 1).resultOption().isDefined)
    }
  }

  test("refreshRow reads the current state of the document") {
    withUpdateDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(resultSet.next())
      updateDao().updateOne(Map("_id" -> 1), Updates.set("name", "changed")).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("name"), "changed")
    }
  }

  private def selectUpdatable() = {
    val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
    assert(resultSet.next())
    resultSet
  }

  private def reselectBytes(): scala.Array[Byte] = {
    val resultSet = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
    assert(resultSet.next())
    resultSet.getBytes("name")
  }

  test("updateBlob stores binary") {
    withUpdateDocs {
      val bytes     = (0 to 255).map(_.toByte).toArray
      val resultSet = selectUpdatable()
      resultSet.updateBlob("name", new java.io.ByteArrayInputStream(bytes))
      resultSet.updateRow()
      assert(reselectBytes().sameElements(bytes))
    }
  }

  test("updateBinaryStream length is honoured") {
    withUpdateDocs {
      val bytes     = (0 until 10).map(_.toByte).toArray
      val resultSet = selectUpdatable()
      resultSet.updateBinaryStream("name", new java.io.ByteArrayInputStream(bytes), 4L)
      resultSet.updateRow()
      assert(reselectBytes().sameElements(bytes.take(4)))
    }
  }

  test("updateBinaryStream int length variant") {
    withUpdateDocs {
      val bytes     = (0 until 10).map(_.toByte).toArray
      val resultSet = selectUpdatable()
      resultSet.updateBinaryStream("name", new java.io.ByteArrayInputStream(bytes), 4)
      resultSet.updateRow()
      assert(reselectBytes().sameElements(bytes.take(4)))
    }
  }

  test("updateClob keeps non-ASCII") {
    withUpdateDocs {
      val resultSet = selectUpdatable()
      resultSet.updateClob("name", new javax.sql.rowset.serial.SerialClob("äöü€".toCharArray))
      resultSet.updateRow()
      val check = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
      assert(check.next())
      assertEquals(check.getString("name"), "äöü€")
    }
  }

  private def reselectString(): String = {
    val check = connection.createStatement().executeQuery(s"select _id, name from $updateCollection where _id = 1")
    assert(check.next())
    check.getString("name")
  }

  test("updateBlob with an empty Blob stores no bytes") {
    withUpdateDocs {
      val resultSet = selectUpdatable()
      resultSet.updateBlob("name", new javax.sql.rowset.serial.SerialBlob(scala.Array.emptyByteArray))
      resultSet.updateRow()
      assertEquals(reselectBytes().length, 0)
    }
  }

  test("updateClob and updateNClob with a reader honour the length by label and by index") {
    withUpdateDocs {
      val byLabel = selectUpdatable()
      byLabel.updateClob("name", new java.io.StringReader("abcdef"), 3L)
      byLabel.updateRow()
      val labelValue = reselectString()
      val byIndex    = selectUpdatable()
      byIndex.updateClob(2, new java.io.StringReader("abcdef"), 3L)
      byIndex.updateRow()
      assertEquals(labelValue, "abc")
      assertEquals(reselectString(), labelValue)
      val nClob = selectUpdatable()
      nClob.updateNClob("name", new java.io.StringReader("uvwxyz"), 2L)
      nClob.updateRow()
      assertEquals(reselectString(), "uv")
    }
  }

  test("an invalid stream length is a SQLException") {
    withUpdateDocs {
      val resultSet = selectUpdatable()
      intercept[SQLException](resultSet.updateBinaryStream("name", new java.io.ByteArrayInputStream(scala.Array[Byte](1)), Int.MaxValue.toLong + 1))
      intercept[SQLException](resultSet.updateBinaryStream("name", new java.io.ByteArrayInputStream(scala.Array[Byte](1)), -5L))
    }
  }

  test("a null stream or reader sets NULL") {
    withUpdateDocs {
      val resultSet = selectUpdatable()
      resultSet.updateBinaryStream("name", null.asInstanceOf[java.io.InputStream], 4L)
      assertEquals(resultSet.getString("name"), null)
      resultSet.updateCharacterStream("name", null.asInstanceOf[java.io.Reader])
      assertEquals(resultSet.getString("name"), null)
    }
  }

  test("a rejected stream update leaves the stream unread") {
    withUpdateDocs {
      val readOnly = connection.createStatement().executeQuery(s"select name, count(*) as cnt from $updateCollection group by name")
      assert(readOnly.next())
      val stream = new java.io.ByteArrayInputStream(scala.Array[Byte](1, 2, 3))
      intercept[SQLException](readOnly.updateBinaryStream("name", stream, 3L))
      assertEquals(stream.available(), 3)
      val resultSet = selectUpdatable()
      intercept[SQLException](resultSet.updateBlob("does_not_exist", stream))
      assertEquals(stream.available(), 3)
    }
  }

  private val refreshCollection = "jdbc_rs_refresh"

  private def withRefreshDocs(test: => Unit): Unit = {
    updateDao(refreshCollection).deleteMany(Document()).result()
    updateDao(refreshCollection).insertOne(Document("_id" -> 1, "name" -> "a", "a" -> Document("b" -> "old", "c" -> 1))).result()
    try test
    finally updateDao(refreshCollection).deleteMany(Document()).result()
  }

  test("refreshRow keeps an aliased label: the alias reads the refreshed value") {
    withRefreshDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name as n from $refreshCollection where _id = 1")
      assert(resultSet.next())
      assertEquals(resultSet.getString("n"), "a")
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("name", "refreshed")).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("n"), "refreshed")
      assertEquals(resultSet.getString(2), "refreshed")
      // the labels of the row stay the selected ones
      assertEquals((1 to 2).map(resultSet.getMetaData.getColumnLabel).toList, List("_id", "n"))
    }
  }

  test("refreshRow keeps a nested path label, with and without an alias") {
    withRefreshDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, a.b, a.c as c from $refreshCollection where _id = 1")
      assert(resultSet.next())
      assertEquals(resultSet.getString("a.b"), "old")
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.combine(Updates.set("a.b", "new"), Updates.set("a.c", 2))).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("a.b"), "new")
      assertEquals(resultSet.getInt("c"), 2)
      assert(!resultSet.wasNull())
    }
  }

  test("refreshRow drops the pending update of the row, a later updateRow writes the aliased column of the refreshed row") {
    withRefreshDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name as n from $refreshCollection where _id = 1")
      assert(resultSet.next())
      resultSet.updateString("n", "pending")
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("name", "refreshed")).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("n"), "refreshed")
      resultSet.updateString("n", "written")
      resultSet.updateRow()
      assertEquals(updateDao(refreshCollection).find("_id", 1).result()("name").asString().getValue, "written")
    }
  }

  test("an explicit CONCUR_READ_ONLY statement yields a read-only result set whose update methods throw SQLException") {
    withUpdateDocs {
      val sql        = s"select _id, name from $updateCollection where _id = 1"
      val resultSets = List(
        connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY).executeQuery(sql),
        connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY).executeQuery(),
        connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY, ResultSet.CLOSE_CURSORS_AT_COMMIT).executeQuery(sql)
      )
      resultSets.foreach {
        resultSet =>
          assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
          assert(resultSet.next())
          intercept[SQLException](resultSet.updateString("name", "b"))
          intercept[SQLException](resultSet.updateRow())
          intercept[SQLException](resultSet.deleteRow())
          intercept[SQLException](resultSet.insertRow())
      }
      assertEquals(updateDao().find("_id", 1).result()("name").asString().getValue, "a")
      assertEquals(updateDao().count().result(), 2L)
    }
  }

  test("the default statement keeps its updatable result sets, CONCUR_UPDATABLE is subject to the query shape") {
    withUpdateDocs {
      val sql = s"select _id, name from $updateCollection where _id = 1"
      assertEquals(connection.createStatement().executeQuery(sql).getConcurrency, ResultSet.CONCUR_UPDATABLE)
      assertEquals(connection.prepareStatement(sql).executeQuery().getConcurrency, ResultSet.CONCUR_UPDATABLE)
      assertEquals(
        connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE).executeQuery(sql).getConcurrency,
        ResultSet.CONCUR_UPDATABLE
      )
      val grouped = connection
        .createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)
        .executeQuery(s"select name, count(*) as cnt from $updateCollection group by name")
      assertEquals(grouped.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      // the statements keep reporting what they were created with
      assertEquals(connection.createStatement().getResultSetConcurrency, ResultSet.CONCUR_READ_ONLY)
    }
  }

  test("the metadata type of a column comes from the first row with a non-null value among the held rows") {
    val rows = Vector(
      Document("id" -> 1, "total" -> org.mongodb.scala.bson.BsonNull(), "note" -> org.mongodb.scala.bson.BsonNull()),
      Document("id" -> 2),
      Document("id" -> 3, "total" -> 10L, "note"                               -> "n")
    )
    val resultSet = new MongoDbResultSet(null, new dev.mongocamp.driver.mongodb.jdbc.resultSet.ListRowSource(rows), 0, List("id", "total", "note"))
    val metaData  = resultSet.getMetaData
    assertEquals((1 to 3).map(metaData.getColumnLabel).toList, List("id", "total", "note"))
    assertEquals(metaData.getColumnType(1), Types.INTEGER)
    assertEquals(metaData.getColumnType(2), Types.BIGINT)
    assertEquals(metaData.getColumnType(3), Types.VARCHAR)
    // a column without any value stays NULL
    val onlyNull = new MongoDbResultSet(null, new dev.mongocamp.driver.mongodb.jdbc.resultSet.ListRowSource(Vector(rows.head)), 0, List("id", "total"))
    assertEquals(onlyNull.getMetaData.getColumnType(2), Types.NULL)
  }

  test("refreshRow re-runs the query: computed columns, missing fields and unselected sub-fields") {
    withRefreshDocs {
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("age", 10)).result()
      val resultSet = connection
        .createStatement()
        .executeQuery(s"select _id, age + 1 as next, upper(name) as name, a.b as ab, extra from $refreshCollection where _id = 1")
      assert(resultSet.next())
      assertEquals(resultSet.getInt("next"), 11)
      assertEquals(resultSet.getString("name"), "A")
      assertEquals(resultSet.getString("ab"), "old")
      assertEquals(resultSet.getString("extra"), null)
      updateDao(refreshCollection)
        .updateOne(Map("_id" -> 1), Updates.combine(Updates.set("age", 20), Updates.set("name", "z"), Updates.set("a.b", "new"), Updates.set("extra", "now")))
        .result()
      resultSet.refreshRow()
      assertEquals(resultSet.getInt("next"), 21)
      assertEquals(resultSet.getString("name"), "Z")
      assertEquals(resultSet.getString("ab"), "new")
      assertEquals(resultSet.getString("extra"), "now")
    }
  }

  test("refreshRow of an unaliased nested path holds only the selected sub-field") {
    withRefreshDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, a.b from $refreshCollection where _id = 1")
      assert(resultSet.next())
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("a.b", "new")).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("a.b"), "new")
      val a = resultSet.asInstanceOf[MongoDbResultSet].getDocument("a").asDocument()
      assertEquals(a.keySet().size(), 1)
      assertEquals(a.getString("b").getValue, "new")
    }
  }

  test("setQueryTimeout after the query does not change the timeouts of refreshRow") {
    withRefreshDocs {
      // without a timeout at execution: no server limit, the client wait stays the one of the execution
      val plain       = connection.createStatement().asInstanceOf[MongoPreparedStatement]
      val plainResult = plain.executeQuery(s"select _id, name from $refreshCollection where _id = 1")
      assert(plainResult.next())
      plain.setQueryTimeout(1)
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("name", "z")).result()
      plainResult.refreshRow()
      assertEquals(plainResult.getString("name"), "z")
      val (plainServer, plainClient) = plain.lastRefreshTimeouts.get
      assertEquals(plainServer, Duration.Inf)
      // the default client wait of 10 seconds of the execution
      assertEquals(plainClient, Duration(10, TimeUnit.SECONDS))

      // with 30 seconds at execution, a later setQueryTimeout(1) is not used
      val timed = connection.createStatement().asInstanceOf[MongoPreparedStatement]
      timed.setQueryTimeout(30)
      val timedResult = timed.executeQuery(s"select _id, name from $refreshCollection where _id = 1")
      assert(timedResult.next())
      timed.setQueryTimeout(1)
      timedResult.refreshRow()
      val (timedServer, timedClient) = timed.lastRefreshTimeouts.get
      assertEquals(timedServer, Duration(30, TimeUnit.SECONDS))
      assertEquals(timedClient, Duration(30, TimeUnit.SECONDS) + timed.clientWaitGrace)
    }
  }

  test("the warning of an explicit CONCUR_UPDATABLE has SQLState 01000, is cleared by the next execution and by a batch, and a failed execution sets none") {
    withUpdateDocs {
      val statement = connection.prepareStatement(
        s"select name, count(*) as cnt from $updateCollection group by name",
        ResultSet.TYPE_FORWARD_ONLY,
        ResultSet.CONCUR_UPDATABLE
      )
      statement.executeQuery()
      assert(statement.getWarnings != null)
      assertEquals(statement.getWarnings.getSQLState, "01000")
      statement.executeQuery()
      assert(statement.getWarnings.getNextWarning == null)
      val plain = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)
      plain.executeQuery(s"select name, count(*) as cnt from $updateCollection group by name")
      assert(plain.getWarnings != null)
      plain.executeQuery(s"select _id, name from $updateCollection")
      assertEquals(plain.getWarnings, null)
      plain.executeQuery(s"select name, count(*) as cnt from $updateCollection group by name")
      assert(plain.getWarnings != null)
      plain.addBatch(s"update $updateCollection set age = 1 where _id = 1")
      plain.executeBatch()
      assertEquals(plain.getWarnings, null)
      plain.executeQuery(s"select name, count(*) as cnt from $updateCollection group by name")
      intercept[SQLException](plain.executeQuery("select from from"))
      assertEquals(plain.getWarnings, null)
    }
  }

  test("an explicit CONCUR_READ_ONLY with prepareCall of 3 arguments") {
    withUpdateDocs {
      val resultSet =
        connection.prepareCall(s"select _id, name from $updateCollection where _id = 1", ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY).executeQuery()
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(resultSet.next())
      intercept[SQLException](resultSet.updateString("name", "b"))
    }
  }

  test("refreshRow of a deleted row throws SQLException, a row that no longer matches the WHERE reads the stored value") {
    withRefreshDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $refreshCollection where name = 'a'")
      assert(resultSet.next())
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("name", "other")).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("name"), "other")
      val deleted = connection.createStatement().executeQuery(s"select _id, name from $refreshCollection")
      assert(deleted.next())
      updateDao(refreshCollection).deleteMany(Document()).result()
      val e = intercept[SQLException](deleted.refreshRow())
      assert(e.getMessage.contains("the row was deleted"), e.getMessage)
    }
  }

  test("updateRow of a column of the WHERE, then refreshRow reads the stored value") {
    withRefreshDocs {
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("status", "open")).result()
      val resultSet = connection.createStatement().executeQuery(s"select _id, status from $refreshCollection where status = 'open'")
      assert(resultSet.next())
      resultSet.updateString("status", "closed")
      resultSet.updateRow()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("status"), "closed")
    }
  }

  test("refreshRow of a single table with a dotted alias keeps the label of an aliased column") {
    withRefreshDocs {
      val resultSet = connection.createStatement().executeQuery(s"""select _id, "a.b".name as n from $refreshCollection "a.b"""")
      assert(resultSet.next())
      assertEquals(resultSet.getString("n"), "a")
      updateDao(refreshCollection).updateOne(Map("_id" -> 1), Updates.set("name", "refreshed")).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("n"), "refreshed")
    }
  }

  test("refreshRow of a query with OFFSET and LIMIT still finds the row") {
    withRefreshDocs {
      updateDao(refreshCollection).insertOne(Document("_id" -> 2, "name" -> "b")).result()
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $refreshCollection order by _id limit 1 offset 1")
      assert(resultSet.next())
      assertEquals(resultSet.getInt("_id"), 2)
      updateDao(refreshCollection).updateOne(Map("_id" -> 2), Updates.set("name", "bb")).result()
      resultSet.refreshRow()
      assertEquals(resultSet.getString("name"), "bb")
    }
  }

  test("refreshRow drops a pending update: updateRow afterwards writes nothing") {
    withRefreshDocs {
      val resultSet = connection.createStatement().executeQuery(s"select _id, name from $refreshCollection where _id = 1")
      assert(resultSet.next())
      resultSet.updateString("name", "pending")
      resultSet.refreshRow()
      assertEquals(resultSet.getString("name"), "a")
      resultSet.updateRow()
      assertEquals(updateDao(refreshCollection).find("_id", 1).result()("name").asString().getValue, "a")
    }
  }

  test("an explicit CONCUR_READ_ONLY: prepareStatement and prepareCall with 4 arguments, execute and getResultSet, refreshRow throws") {
    withUpdateDocs {
      val sql         = s"select _id, name from $updateCollection where _id = 1"
      val type1       = ResultSet.TYPE_FORWARD_ONLY
      val ro          = ResultSet.CONCUR_READ_ONLY
      val holdable    = ResultSet.CLOSE_CURSORS_AT_COMMIT
      val fromPrepare = connection.prepareStatement(sql, type1, ro, holdable).executeQuery()
      val fromCall    = connection.prepareCall(sql, type1, ro, holdable).executeQuery()
      val statement   = connection.createStatement(type1, ro)
      assert(statement.execute(sql))
      val fromExecute = statement.getResultSet
      List(fromPrepare, fromCall, fromExecute).foreach {
        resultSet =>
          assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
          assert(resultSet.next())
          val e = intercept[SQLException](resultSet.updateString("name", "b"))
          assert(e.getMessage.contains("CONCUR_READ_ONLY"), e.getMessage)
          intercept[SQLException](resultSet.refreshRow())
      }
    }
  }

  test("an explicit CONCUR_READ_ONLY also holds for a streamed result set") {
    withUpdateDocs {
      val statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)
      statement.setFetchSize(1)
      val resultSet = statement.executeQuery(s"select _id, name from $updateCollection order by _id")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(resultSet.next())
      intercept[SQLException](resultSet.updateString("name", "b"))
      resultSet.close()
    }
  }

  test("an explicit CONCUR_UPDATABLE on a query that cannot be updated gives a SQLWarning on the statement") {
    withUpdateDocs {
      val statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)
      statement.executeQuery(s"select _id, name from $updateCollection")
      assertEquals(statement.getWarnings, null)
      val resultSet = statement.executeQuery(s"select name, count(*) as cnt from $updateCollection group by name")
      assertEquals(resultSet.getConcurrency, ResultSet.CONCUR_READ_ONLY)
      assert(statement.getWarnings != null)
      assert(statement.getWarnings.getMessage.contains("CONCUR_UPDATABLE"), statement.getWarnings.getMessage)
      statement.clearWarnings()
      assertEquals(statement.getWarnings, null)
      assertEquals(connection.createStatement().getWarnings, null)
    }
  }

}
