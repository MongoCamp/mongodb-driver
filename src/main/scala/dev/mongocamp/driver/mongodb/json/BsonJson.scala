package dev.mongocamp.driver.mongodb.json

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import io.circe.Json
import java.time.Instant
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonValue
import org.bson.types.Decimal128
import scala.jdk.CollectionConverters._

/** Converts a [[org.bson.BsonValue]] directly to circe `Json`. The result equals `encodeAnyToJson(BsonConverter.fromBson(value))` (documents as
  * `asMap` converts them), without the intermediate `Map` and `Document` objects. Object keys keep the order of the document.
  *
  * Documents and arrays are converted recursively, so a document inside nested arrays is a JSON object. All types without a direct conversion (binary,
  * regex, symbol, ...) are delegated to the old encoder. A `Decimal128` of NaN or an infinity is written as a string (`"NaN"`, `"Infinity"`, `"-Infinity"`).
  */
private[mongodb] object BsonJson {

  def toJson(value: BsonValue): Json = {
    value match {
      case d: BsonDocument => documentToJson(d)
      case a: BsonArray    => arrayToJson(a)
      case other           => scalarToJson(other)
    }
  }

  private def documentToJson(document: BsonDocument): Json = {
    Json.fromFields(
      document
        .entrySet()
        .asScala
        .iterator
        .map(
          entry => (entry.getKey, toJson(entry.getValue))
        )
        .toList
    )
  }

  private def arrayToJson(array: BsonArray): Json = {
    Json.fromValues(
      array.getValues.asScala.iterator.map(toJson).toVector
    )
  }

  // NaN and the infinities have no BigDecimal (fromBson throws an ArithmeticException), so they are written as strings
  private[json] def decimalToJson(value: Decimal128): Json = {
    if (value.isNaN || value.isInfinite) Json.fromString(value.toString)
    else Json.fromBigDecimal(new scala.math.BigDecimal(BsonConverter.decimalToBigDecimal(value)))
  }

  private def scalarToJson(value: BsonValue): Json = {
    value match {
      case s: org.bson.BsonString     => Json.fromString(s.getValue)
      case b: org.bson.BsonBoolean    => Json.fromBoolean(b.getValue)
      case i: org.bson.BsonInt32      => Json.fromInt(i.getValue)
      case l: org.bson.BsonInt64      => Json.fromLong(l.getValue)
      case d: org.bson.BsonDouble     => Json.fromDoubleOrNull(d.doubleValue())
      case d: org.bson.BsonDecimal128 => decimalToJson(d.getValue)
      case o: org.bson.BsonObjectId   => Json.fromString(o.getValue.toHexString)
      case d: org.bson.BsonDateTime   => Json.fromString(Instant.ofEpochMilli(d.getValue).toString)
      // kept bug-compatible with fromBson: the seconds of the timestamp are read as milliseconds
      case t: org.bson.BsonTimestamp => Json.fromString(Instant.ofEpochMilli(t.getTime.toLong).toString)
      case _: org.bson.BsonNull      => Json.Null
      case other                     => CirceConverter.encodeAnyToJson(BsonConverter.fromBson(other))
    }
  }

}
