package dev.mongocamp.driver.mongodb.json

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.database.Secret
import io.circe.Encoder
import io.circe.Json
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.UUID
import org.bson.types.ObjectId
import org.joda.time.DateTime
import org.mongodb.scala.Document
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._

trait CirceConverter {

  def productElementNames(internalProduct: Product): Iterator[String] = {
    internalProduct.productElementNames
  }

  def encodeMapStringAny(a: Map[String, Any]): Json = {
    Json.fromFields(
      a.view.map(
        entry => (entry._1, encodeAnyToJson(entry._2))
      )
    )
  }

  def decodeFromJson(json: Json): Any = {
    json match {
      case a if a.isNumber =>
        val value = a.asNumber.get
        val long  = value.toLong
        if (long.isDefined) {
          long.get
        }
        else {
          value.toDouble
        }
      case a if a.isString =>
        val string = a.asString.get
        if (string.length == 24 && string.substring(10, 11).equals("T") && string.endsWith("Z")) {
          try {
            val date = new DateTime(string)
            date
          }
          catch {
            case _: Exception => string
          }
        }
        else {
          string
        }
      case a if a.isBoolean => a.asBoolean.getOrElse(false)
      case a if a.isArray   =>
        a.asArray.get.toList.map(
          e => decodeFromJson(e)
        )
      case a if a.isObject =>
        a.asObject.get.toMap.map(
          e => (e._1, decodeFromJson(e._2))
        )
      case a if a.isNull => null
      case _             => null
    }
  }

  // `depth` is not used (kept for binary compatibility); the guard for self-containing Java collections is the identity path
  def encodeAnyToJson(a: Any, depth: Int = 0): Json = encodeWithPath(a, depth, null)

  private type Path = java.util.IdentityHashMap[AnyRef, AnyRef]

  // only the mutable Java containers and arrays can contain themselves; the path is created on the first of them, so plain values cost nothing
  private def guarded(value: AnyRef, path: Path)(f: Path => Json): Json = {
    val current = if (path == null) new java.util.IdentityHashMap[AnyRef, AnyRef]() else path
    if (current.containsKey(value)) {
      throw new IllegalArgumentException("Values must not contain themselves")
    }
    current.put(value, value)
    try f(current)
    finally current.remove(value)
  }

  // without a path the public methods are used, so an override in a subclass is called for nested values; the path starts at the first Java container
  private def recurse(e: Any, depth: Int, path: Path): Json = if (path == null) encodeAnyToJson(e, depth) else encodeWithPath(e, depth, path)

  private def encodeWithPath(a: Any, depth: Int, path: Path): Json = {
    a match {
      case s: String                => Json.fromString(s)
      case _: Secret                => Json.fromString(Secret.Mask)
      case b: Boolean               => Json.fromBoolean(b)
      case l: Long                  => Json.fromLong(l)
      case i: Int                   => Json.fromInt(i)
      case bi: BigInt               => Json.fromBigInt(bi)
      case bd: BigDecimal           => Json.fromBigDecimal(bd)
      case d: Double                => Json.fromDoubleOrNull(d)
      case f: Float                 => Json.fromFloatOrNull(f)
      case s: Short                 => Json.fromInt(s.toInt)
      case b: Byte                  => Json.fromInt(b.toInt)
      case bd: java.math.BigDecimal => Json.fromBigDecimal(BigDecimal(bd))
      case bi: java.math.BigInteger => Json.fromBigInt(BigInt(bi))
      case option: Option[_]        =>
        option
          .map(
            e => recurse(e, depth, path)
          )
          .getOrElse(Json.Null)
      case d: Date     => Encoder.encodeString.apply(Instant.ofEpochMilli(d.getTime).toString)
      case d: DateTime => Encoder.encodeString.apply(d.toInstant.toString)
      case d: Duration => Json.fromString(d.toString)
      case o: ObjectId => Encoder.encodeString.apply(o.toHexString)
      case u: UUID     => Json.fromString(u.toString)
      case t @ (_: java.time.temporal.TemporalAccessor | _: java.time.temporal.TemporalAmount | _: ZoneId) => Json.fromString(t.toString)
      case j @ (_: org.joda.time.ReadableInstant | _: org.joda.time.ReadablePartial | _: org.joda.time.ReadablePeriod | _: org.joda.time.ReadableDuration |
          _: org.joda.time.DateTimeZone) =>
        Json.fromString(j.toString)
      case m: Map[_, _] =>
        // keys that are not strings are converted with toString
        val stringKeyed = m
          .asInstanceOf[Map[Any, Any]]
          .map(
            entry => (String.valueOf(entry._1), entry._2)
          )
        if (path == null) encodeMapStringAny(stringKeyed)
        else
          Json.fromFields(
            stringKeyed.view.map(
              entry => (entry._1, encodeWithPath(entry._2, depth, path))
            )
          )
      case seq: Seq[_] =>
        Json.arr(
          seq.map(
            e => recurse(e, depth, path)
          )*
        )
      case set: Set[_] =>
        Json.arr(
          set
            .map(
              e => recurse(e, depth, path)
            )
            .toList*
        )
      case r: Document => BsonJson.toJson(r.toBsonDocument)
      // raw BSON values: BsonDocument and BsonArray are Java Map/List too, so they must come before the Java cases
      case d: org.bson.BsonDocument                              => BsonJson.toJson(d)
      case a: org.bson.BsonArray                                 => BsonJson.toJson(a)
      case d: org.bson.BsonDecimal128                            => BsonJson.decimalToJson(d.getValue)
      case v: org.bson.BsonValue                                 => bsonScalar(v, depth, path)
      case d: org.mongodb.scala.bson.collection.mutable.Document => BsonJson.toJson(d.toBsonDocument)
      case d: org.bson.types.Decimal128                          => BsonJson.decimalToJson(d)
      case m: java.util.Map[_, _]                                =>
        guarded(m, path) {
          p =>
            Json.fromFields(
              m.entrySet()
                .iterator()
                .asScala
                .map(
                  entry => (String.valueOf(entry.getKey), encodeWithPath(entry.getValue, depth, p))
                )
                .toList
            )
        }
      case c: java.util.Collection[_] =>
        guarded(c, path) {
          p =>
            Json.fromValues(
              c.iterator()
                .asScala
                .map(
                  e => encodeWithPath(e, depth, p)
                )
                .toVector
            )
        }
      // binary data is a JSON array of numbers, the format of circe's default Array[Byte] decoder (so case classes with binary fields can be read back)
      case b: Array[Byte] =>
        Json.fromValues(
          b.iterator
            .map(
              x => Json.fromInt(x.toInt)
            )
            .toVector
        )
      case a: Array[_] =>
        guarded(a.asInstanceOf[AnyRef], path) {
          p =>
            Json.fromValues(
              a.iterator
                .map(
                  e => encodeWithPath(e, depth, p)
                )
                .toVector
            )
        }
      case e: Enumeration#Value                                 => Json.fromString(e.toString)
      case e: Product if EnumValues.isValueWithoutParameters(e) => Json.fromString(e.toString)
      case product: Product                                     =>
        // the first occurrence of a repeated field name wins (as in 3.3.7), the key keeps the position of the first occurrence
        val seen = scala.collection.mutable.HashSet.empty[String]
        Json.fromFields(
          productElementNames(product)
            .zip(product.productIterator)
            .filter {
              case (key, _) => seen.add(key)
            }
            .map {
              case (key, value) => (key, recurse(value, depth, path))
            }
            .toList
        )
      case null     => Json.Null
      case any: Any => Json.fromString(any.toString)
    }
  }

  // fromBson returns an unknown BsonValue unchanged (toString fallback, no recursion: a converted value is never a BsonValue). BsonTimestamp and
  // BsonRegularExpression would lose information (seconds as milliseconds, the options), a UUID binary of the wrong length throws: all three keep toString.
  private def bsonScalar(v: org.bson.BsonValue, depth: Int, path: Path): Json = {
    val converted: Any = v match {
      case _: org.bson.BsonTimestamp | _: org.bson.BsonRegularExpression => v
      case _                                                             =>
        try BsonConverter.fromBson(v)
        catch {
          case _: org.bson.BSONException => v
        }
    }
    converted match {
      case same: org.bson.BsonValue if same eq v => Json.fromString(v.toString)
      case other                                 => encodeWithPath(other, depth, path)
    }
  }
}

object CirceConverter extends CirceConverter
