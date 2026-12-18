package dev.mongocamp.driver.mongodb.json

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import io.circe.Json
import java.time.Instant
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonValue
import scala.jdk.CollectionConverters._

/** Converts a [[org.bson.BsonValue]] directly to circe `Json`. The result equals `encodeAnyToJson(BsonConverter.fromBson(value))` (documents as
  * `asMap` converts them), without the intermediate `Map` and `Document` objects. Object keys keep the order of the document.
  *
  * The old path has two quirks that are kept on purpose, so the JSON of a typed read does not change:
  *   - a document inside an array inside an array is not converted by `asMap`, it is encoded as a product (`{"underlying": "<BsonDocument.toString>"}`)
  *   - all types without a direct conversion (binary, regex, symbol, ...) are delegated to the old encoder
  */
private[mongodb] object BsonJson {

  def toJson(value: BsonValue): Json = {
    value match {
      case d: BsonDocument => documentToJson(d)
      // a top level array is encoded like the old path encodes a list that `asMap` did not convert (documents in it are not converted)
      case a: BsonArray => CirceConverter.encodeAnyToJson(BsonConverter.fromBson(a))
      case other        => scalarToJson(other)
    }
  }

  private def documentToJson(document: BsonDocument): Json = {
    Json.fromFields(
      document
        .entrySet()
        .asScala
        .iterator
        .map(
          entry => (entry.getKey, fieldToJson(entry.getValue))
        )
        .toList
    )
  }

  // a value of a document: documents inside a direct array are converted, deeper arrays are not
  private def fieldToJson(value: BsonValue): Json = {
    value match {
      case d: BsonDocument => documentToJson(d)
      case a: BsonArray =>
        Json.fromValues(
          a.getValues.asScala.toList.map {
            case d: BsonDocument   => documentToJson(d)
            case nested: BsonArray => CirceConverter.encodeAnyToJson(BsonConverter.fromBson(nested))
            case other             => scalarToJson(other)
          }
        )
      case other => scalarToJson(other)
    }
  }

  private def scalarToJson(value: BsonValue): Json = {
    value match {
      case s: org.bson.BsonString     => Json.fromString(s.getValue)
      case b: org.bson.BsonBoolean    => Json.fromBoolean(b.getValue)
      case i: org.bson.BsonInt32      => Json.fromInt(i.getValue)
      case l: org.bson.BsonInt64      => Json.fromLong(l.getValue)
      case d: org.bson.BsonDouble     => Json.fromDoubleOrNull(d.doubleValue())
      case d: org.bson.BsonDecimal128 => Json.fromBigDecimal(new scala.math.BigDecimal(d.getValue.bigDecimalValue()))
      case o: org.bson.BsonObjectId   => Json.fromString(o.getValue.toHexString)
      case d: org.bson.BsonDateTime   => Json.fromString(Instant.ofEpochMilli(d.getValue).toString)
      // kept bug-compatible with fromBson: the seconds of the timestamp are read as milliseconds
      case t: org.bson.BsonTimestamp => Json.fromString(Instant.ofEpochMilli(t.getTime.toLong).toString)
      case _: org.bson.BsonNull      => Json.Null
      case other                     => CirceConverter.encodeAnyToJson(BsonConverter.fromBson(other))
    }
  }

}
