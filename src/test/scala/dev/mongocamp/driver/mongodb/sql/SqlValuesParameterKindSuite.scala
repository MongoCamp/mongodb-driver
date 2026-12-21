package dev.mongocamp.driver.mongodb.sql

import munit.FunSuite
import org.bson.BsonArray
import org.bson.BsonBinary
import org.bson.BsonDecimal128
import org.bson.BsonDocument
import org.bson.BsonDouble
import org.bson.BsonObjectId
import org.bson.BsonValue
import org.bson.types.Decimal128
import org.bson.types.ObjectId

class SqlValuesParameterKindSuite extends FunSuite {

  private def kind(value: BsonValue): String = {
    val holder = new MongoSqlQueryHolder()
    holder.structuredParameters = Map("p" -> value)
    holder.parameterKind("p")
  }

  test("parameterKind names every kind of bound parameter") {
    assertEquals(kind(new BsonDocument()), "a document or array parameter")
    assertEquals(kind(new BsonArray()), "a document or array parameter")
    assertEquals(kind(new BsonBinary(Array[Byte](1))), "a byte array parameter")
    assertEquals(kind(new BsonDouble(Double.NaN)), "a bound NaN, Infinity or decimal parameter")
    assertEquals(kind(new BsonDecimal128(Decimal128.parse("1.50"))), "a bound NaN, Infinity or decimal parameter")
  }

  test("parameterKind has its own label for an ObjectId parameter") {
    assertEquals(kind(new BsonObjectId(new ObjectId())), "an ObjectId parameter")
  }
}
