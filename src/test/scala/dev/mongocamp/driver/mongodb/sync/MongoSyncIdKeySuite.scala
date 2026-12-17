package dev.mongocamp.driver.mongodb.sync

import munit.FunSuite
import org.mongodb.scala.bson.BsonDecimal128
import org.mongodb.scala.bson.BsonDouble
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonString
import org.bson.types.Decimal128

class MongoSyncIdKeySuite extends FunSuite {
  private val operation = MongoSyncOperation("any")

  test("characterization: a negative zero Double id matches the integer 0 id like 0.0 does") {
    assertEquals(operation.idKey(BsonDouble(-0.0)), operation.idKey(BsonInt32(0)))
    assertEquals(operation.idKey(BsonDouble(-0.0)), operation.idKey(BsonDouble(0.0)))
  }

  test("a negative zero Decimal128 id matches the integer 0 id") {
    assertEquals(operation.idKey(BsonDecimal128(Decimal128.NEGATIVE_ZERO)), operation.idKey(BsonInt64(0L)))
  }

  test("characterization: numbers match by value across types, other values are kept") {
    assertEquals(operation.idKey(BsonDouble(1.0)), operation.idKey(BsonInt32(1)))
    assertNotEquals(operation.idKey(BsonDouble(1.5)), operation.idKey(BsonInt32(1)))
    assertEquals(operation.idKey(BsonString("a")), BsonString("a"): Any)
    assertNotEquals(operation.idKey(BsonDouble(Double.NaN)), operation.idKey(BsonInt32(0)))
  }

  test("a Decimal128 negative zero key equals the Int32 0 and the Double 0.0 key") {
    val key = operation.idKey(BsonDecimal128(Decimal128.NEGATIVE_ZERO))
    assertEquals(key, operation.idKey(BsonInt32(0)))
    assertEquals(key, operation.idKey(BsonDouble(0.0)))
  }

  test("Double and Decimal128 NaN and Infinity ids match each other") {
    assertEquals(operation.idKey(BsonDouble(Double.NaN)), operation.idKey(BsonDecimal128(Decimal128.NaN)))
    assertEquals(operation.idKey(BsonDouble(Double.PositiveInfinity)), operation.idKey(BsonDecimal128(Decimal128.POSITIVE_INFINITY)))
    assertEquals(operation.idKey(BsonDouble(Double.NegativeInfinity)), operation.idKey(BsonDecimal128(Decimal128.NEGATIVE_INFINITY)))
    assertNotEquals(operation.idKey(BsonDouble(Double.PositiveInfinity)), operation.idKey(BsonDouble(Double.NegativeInfinity)))
  }
}
