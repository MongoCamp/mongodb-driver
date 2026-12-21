package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import java.sql.ResultSet
import java.sql.SQLException
import munit.FunSuite
import org.bson.BsonBoolean
import org.bson.BsonDecimal128
import org.bson.BsonDocument
import org.bson.BsonDouble
import org.bson.BsonInt32
import org.bson.BsonInt64
import org.bson.BsonNull
import org.bson.BsonObjectId
import org.bson.BsonString
import org.bson.BsonValue
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import org.mongodb.scala.bson.collection.immutable.Document

// Task 2a: exact numeric getters. RED = fails on the code before Task 2b, characterization = passes already.
// The counter seam `numberFormatFallbacks` is expected as `private[jdbc] var numberFormatFallbacks: Long` on MongoDbResultSet (per instance).
class MongoDbResultSetNumericSuite extends FunSuite {

  private def doc(pairs: (String, BsonValue)*): Document = {
    val bson = new BsonDocument()
    pairs.foreach { case (k, v) => bson.put(k, v) }
    Document(bson)
  }

  // one row with one column "v" (column index 1), positioned on the row
  private def single(value: BsonValue): MongoDbResultSet = {
    val rs = new MongoDbResultSet(null, List(doc("v" -> value)), 0)
    assert(rs.next())
    rs
  }

  private def dec(s: String): BsonValue = new BsonDecimal128(Decimal128.parse(s))

  // ---- getLong exact (RED: the old code goes through double)

  test("RED getLong of Int64 2^53+1 is exact by label and by index (old: rounds to 2^53)") {
    val rs = single(new BsonInt64(9007199254740993L))
    assertEquals(rs.getLong("v"), 9007199254740993L)
    assertEquals(rs.getLong(1), 9007199254740993L)
  }

  test("RED getLong of Int64 Long.MinValue + 1 is exact by label and by index (old: rounds through double)") {
    val rs = single(new BsonInt64(Long.MinValue + 1))
    assertEquals(rs.getLong("v"), Long.MinValue + 1)
    assertEquals(rs.getLong(1), Long.MinValue + 1)
  }

  test("characterization getLong of Int64 Long.MinValue and Long.MaxValue (representable as double)") {
    assertEquals(single(new BsonInt64(Long.MinValue)).getLong("v"), Long.MinValue)
    assertEquals(single(new BsonInt64(Long.MinValue)).getLong(1), Long.MinValue)
    assertEquals(single(new BsonInt64(Long.MaxValue)).getLong("v"), Long.MaxValue)
    assertEquals(single(new BsonInt64(Long.MaxValue)).getLong(1), Long.MaxValue)
  }

  test("characterization getLong of Int32 by label and by index") {
    val rs = single(new BsonInt32(-42))
    assertEquals(rs.getLong("v"), -42L)
    assertEquals(rs.getLong(1), -42L)
  }

  // ---- getBigDecimal exact (RED)

  test("RED getBigDecimal of Decimal128 12345678901234567890.123456789 is exact (old: double)") {
    val rs       = single(dec("12345678901234567890.123456789"))
    val expected = new java.math.BigDecimal("12345678901234567890.123456789")
    assertEquals(rs.getBigDecimal("v"), expected)
    assertEquals(rs.getBigDecimal(1), expected)
  }

  test("RED getBigDecimal of Int64 Long.MaxValue is exact (old: 9223372036854775808)") {
    val rs       = single(new BsonInt64(Long.MaxValue))
    val expected = new java.math.BigDecimal("9223372036854775807")
    assertEquals(rs.getBigDecimal("v"), expected)
    assertEquals(rs.getBigDecimal(1), expected)
  }

  test("characterization getBigDecimal of Int32 and wasNull for a null value") {
    assertEquals(single(new BsonInt32(7)).getBigDecimal("v").longValueExact(), 7L)
    val rs = single(BsonNull.VALUE)
    assertEquals(rs.getBigDecimal("v"), null)
    assert(rs.wasNull())
  }

  // ---- getInt saturation

  test("characterization getInt of Int64 3000000000 saturates to Int.MaxValue by label") {
    assertEquals(single(new BsonInt64(3000000000L)).getInt("v"), Int.MaxValue)
  }

  test("RED getInt of Int64 3000000000 saturates to Int.MaxValue by index (old: wraps)") {
    assertEquals(single(new BsonInt64(3000000000L)).getInt(1), Int.MaxValue)
  }

  test("RED getInt of Int64 -3000000000 saturates to Int.MinValue by index (old: wraps)") {
    assertEquals(single(new BsonInt64(-3000000000L)).getInt(1), Int.MinValue)
  }

  // ---- Decimal128 out of range

  test("characterization getLong of Decimal128 1e20 saturates to Long.MaxValue without exception") {
    val rs = single(dec("1E+20"))
    assertEquals(rs.getLong("v"), Long.MaxValue)
    assertEquals(rs.getLong(1), Long.MaxValue)
  }

  // ---- strings

  test("characterization getLong of string \"12\" is 12 by label and by index") {
    val rs = single(new BsonString("12"))
    assertEquals(rs.getLong("v"), 12L)
    assertEquals(rs.getInt(1), 12)
  }

  test("RED getLong of string \"9007199254740993\" is exact (old: parsed as double)") {
    val rs = single(new BsonString("9007199254740993"))
    assertEquals(rs.getLong("v"), 9007199254740993L)
    assertEquals(rs.getLong(1), 9007199254740993L)
  }

  test("characterization getLong of strings \"1e3\" and \"3.9\" falls back to toDouble.toLong") {
    assertEquals(single(new BsonString("1e3")).getLong("v"), 1000L)
    assertEquals(single(new BsonString("3.9")).getLong("v"), 3L)
    assertEquals(single(new BsonString("1e3")).getLong(1), 1000L)
    assertEquals(single(new BsonString("3.9")).getLong(1), 3L)
  }

  test("characterization getLong of string \"abc\" is 0") {
    assertEquals(single(new BsonString("abc")).getLong("v"), 0L)
    assertEquals(single(new BsonString("abc")).getInt(1), 0)
  }

  // ---- doubles and other characterization

  test("characterization getLong and getInt of double 3.9 truncate to 3") {
    val rs = single(new BsonDouble(3.9))
    assertEquals(rs.getLong("v"), 3L)
    assertEquals(rs.getInt("v"), 3)
    assertEquals(rs.getLong(1), 3L)
    assertEquals(rs.getInt(1), 3)
    assertEquals(rs.getDouble("v"), 3.9)
  }

  test("characterization wasNull for null, missing and present values") {
    val rs = new MongoDbResultSet(null, List(doc("a" -> new BsonInt32(1), "n" -> BsonNull.VALUE), doc("a" -> new BsonInt32(2))), 0)
    assert(rs.next())
    assertEquals(rs.getInt("a"), 1)
    assert(!rs.wasNull())
    assertEquals(rs.getLong("n"), 0L)
    assert(rs.wasNull())
    assert(rs.next())
    assertEquals(rs.getLong("n"), 0L) // missing in this row, known from the first row
    assert(rs.wasNull())
    assertEquals(rs.getLong("a"), 2L)
    assert(!rs.wasNull())
  }

  test("characterization unknown label throws SQLException in every numeric getter") {
    val rs = single(new BsonInt32(1))
    intercept[SQLException](rs.getLong("nope"))
    intercept[SQLException](rs.getInt("nope"))
    intercept[SQLException](rs.getDouble("nope"))
    intercept[SQLException](rs.getBigDecimal("nope"))
  }

  test("characterization getString of ObjectId, String and Int") {
    val id = new ObjectId()
    val rs = new MongoDbResultSet(null, List(doc("o" -> new BsonObjectId(id), "s" -> new BsonString("txt"), "i" -> new BsonInt32(5))), 0)
    assert(rs.next())
    assertEquals(rs.getString("o"), id.toHexString)
    assertEquals(rs.getString("s"), "txt")
    assertEquals(rs.getString("i"), "5")
  }

  // ---- counter seam numberFormatFallbacks (private[jdbc] var on MongoDbResultSet, incremented in the catch of the parse fallback)

  test("characterization numberFormatFallbacks stays 0 for Int, Long, Double, Decimal128 and \"12\"") {
    val rs = new MongoDbResultSet(
      null,
      List(
        doc(
          "i" -> new BsonInt32(1),
          "l" -> new BsonInt64(2L),
          "d" -> new BsonDouble(3.5),
          "x" -> dec("4.5"),
          "s" -> new BsonString("12")
        )
      ),
      0
    )
    assert(rs.next())
    val before = rs.numberFormatFallbacks
    List("i", "l", "d", "x", "s").foreach { c =>
      rs.getLong(c)
      rs.getInt(c)
      rs.getDouble(c)
    }
    (1 to 5).foreach { c =>
      rs.getLong(c)
      rs.getInt(c)
    }
    assertEquals(rs.numberFormatFallbacks - before, 0L)
  }

  test("numberFormatFallbacks is 1 for getLong(\"abc\")") {
    val rs = single(new BsonString("abc"))
    val before = rs.numberFormatFallbacks
    assertEquals(rs.getLong("v"), 0L)
    assertEquals(rs.numberFormatFallbacks - before, 1L)
  }

  test("numberFormatFallbacks is 1 for getInt of \"abc\" by index") {
    val rs = single(new BsonString("abc"))
    val before = rs.numberFormatFallbacks
    assertEquals(rs.getInt(1), 0)
    assertEquals(rs.numberFormatFallbacks - before, 1L)
  }

  // ---- loop (characterization, no timing)

  test("characterization 100000 rows x 4 getters") {
    val rows = (1 to 100000).map { i =>
      doc("i" -> new BsonInt32(i), "l" -> new BsonInt64(i.toLong + 9007199254740000L), "d" -> new BsonDouble(i + 0.5), "s" -> new BsonString(i.toString))
    }.toList
    val rs    = new MongoDbResultSet(null, rows, 0)
    var count = 0L
    var sum   = 0L
    while (rs.next()) {
      count += 1
      sum += rs.getInt("i")
      rs.getLong("l")
      rs.getDouble("d")
      sum += rs.getLong("s")
    }
    assertEquals(count, 100000L)
    assertEquals(sum, 2L * (100000L * 100001L / 2))
  }

  // ---- review findings: strings in getBigDecimal, NaN, Infinity, negative zero

  test("getBigDecimal of numeric strings is exact with the scale of the text") {
    assertEquals(single(new BsonString("0.1")).getBigDecimal("v"), new java.math.BigDecimal("0.1"))
    assertEquals(single(new BsonString(" 1.50 ")).getBigDecimal(1), new java.math.BigDecimal("1.50"))
    assertEquals(single(new BsonString("abc")).getBigDecimal("v").signum(), 0)
  }

  test("getBigDecimal of NaN and Infinity throws SQLException") {
    intercept[SQLException](single(new BsonDouble(Double.NaN)).getBigDecimal("v"))
    intercept[SQLException](single(new BsonDouble(Double.PositiveInfinity)).getBigDecimal(1))
    intercept[SQLException](single(new BsonString("NaN")).getBigDecimal("v"))
    intercept[SQLException](single(dec("NaN")).getBigDecimal("v"))
    intercept[SQLException](single(dec("-Infinity")).getBigDecimal("v"))
  }

  test("Decimal128 NaN, Infinity and negative zero read like a double in getDouble and getLong") {
    assert(single(dec("NaN")).getDouble("v").isNaN)
    assertEquals(single(dec("Infinity")).getDouble("v"), Double.PositiveInfinity)
    assertEquals(single(dec("NaN")).getLong("v"), 0L)
    assertEquals(single(dec("Infinity")).getLong("v"), Long.MaxValue)
    assertEquals(single(dec("-Infinity")).getInt(1), Int.MinValue)
    assertEquals(single(dec("-0")).getLong("v"), 0L)
    assertEquals(single(dec("-0")).getDouble("v"), -0.0)
    assertEquals(single(dec("-0")).getBigDecimal("v").signum(), 0)
  }

  test("getBigDecimal with a scale rounds half up instead of throwing ArithmeticException") {
    assertEquals(single(dec("1.235")).getBigDecimal("v", 2).toPlainString, "1.24")
    assertEquals(single(dec("-1.235")).getBigDecimal("v", 2).toPlainString, "-1.24")
    assertEquals(single(dec("1.5")).getBigDecimal(1, 3).toPlainString, "1.500")
  }

  test("getBigDecimal of a Decimal128 negative zero keeps the scale of the value like getObject and getString") {
    assertEquals(single(dec("-0.000")).getBigDecimal("v").scale(), 3)
    assertEquals(single(dec("-0.000")).getBigDecimal(1).signum(), 0)
    assertEquals(single(dec("-0E+3")).getBigDecimal("v").scale(), -3)
    assertEquals(single(dec("-0")).getBigDecimal("v").scale(), 0)
    assertEquals(single(dec("-0.000")).getLong("v"), 0L)
    List("-0", "-0.000", "-0E+3").foreach {
      text =>
        val rs = single(dec(text))
        assert(rs.getObject("v") != null)
        assert(rs.getString("v") != null)
    }
  }

  test("getBigDecimal of a tiny negative Decimal128 is exact and not zero") {
    assertEquals(single(dec("-1E-6176")).getBigDecimal("v"), new java.math.BigDecimal("-1E-6176"))
    assertEquals(single(dec("-1E-400")).getBigDecimal("v"), new java.math.BigDecimal("-1E-400"))
    assertEquals(single(dec("-1E-400")).getLong("v"), 0L)
  }

  test("numberFormatFallbacks counts getDouble(\"abc\") and getLong(\"NaN\")") {
    val rs     = single(new BsonString("abc"))
    val before = rs.numberFormatFallbacks
    assertEquals(rs.getDouble("v"), 0.0)
    assertEquals(rs.numberFormatFallbacks - before, 1L)
    val nan       = single(new BsonString("NaN"))
    val nanBefore = nan.numberFormatFallbacks
    assertEquals(nan.getLong("v"), 0L)
    assertEquals(nan.numberFormatFallbacks - nanBefore, 1L)
  }

  test("characterization getBigDecimal with scale") {
    assertEquals(single(dec("1.5")).getBigDecimal("v", 2), new java.math.BigDecimal("1.50"))
    assertEquals(single(new BsonInt32(3)).getBigDecimal(1, 1), new java.math.BigDecimal("3.0"))
  }

  test("getObject of a Decimal128 NaN or Infinity throws SQLException") {
    intercept[SQLException](single(dec("NaN")).getObject("v"))
    intercept[SQLException](single(dec("Infinity")).getObject(1))
  }
}
