package dev.mongocamp.driver.mongodb.json

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import io.circe.Decoder
import io.circe.DecodingFailure
import io.circe.HCursor
import io.circe.Json
import java.time.Instant
import org.bson.types.Decimal128
import org.bson.BsonArray
import org.bson.BsonBoolean
import org.bson.BsonDecimal128
import org.bson.BsonDocument
import org.bson.BsonDouble
import org.bson.BsonInt32
import org.bson.BsonInt64
import org.bson.BsonNull
import org.bson.BsonString
import org.bson.BsonValue
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal
import scala.util.Try

/** Converts a [[org.bson.BsonValue]] directly to circe `Json`. The result equals `encodeAnyToJson(BsonConverter.fromBson(value))` (documents as `asMap`
  * converts them), without the intermediate `Map` and `Document` objects. Object keys keep the order of the document.
  *
  * Documents and arrays are converted recursively, so a document inside nested arrays is a JSON object. All types without a direct conversion (binary, regex,
  * symbol, ...) are delegated to the old encoder. A `Decimal128` of NaN or an infinity is written as a string (`"NaN"`, `"Infinity"`, `"-Infinity"`).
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
    Json.fromValues(array.getValues.asScala.iterator.map(toJson).toVector)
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
      // unsigned seconds since epoch -> millis, the increment is dropped
      case t: org.bson.BsonTimestamp => Json.fromString(Instant.ofEpochMilli(Integer.toUnsignedLong(t.getTime) * 1000L).toString)
      case _: org.bson.BsonNull      => Json.Null
      case other                     => CirceConverter.encodeAnyToJson(BsonConverter.fromBson(other))
    }
  }

  // MongoDB rejects documents nested deeper than 100 levels; documents and arrays both count
  private val MaxDepth = 100

  /** Structural counterpart of [[toJson]] without type tags: `null`, boolean and string map directly, arrays to `BsonArray`, objects to `BsonDocument` in JSON
    * order (keys such as `$oid` are plain keys, never extended JSON). Numbers by their text: with `.`, `e` or `E` a `BsonDouble` if `Double.toString` of the
    * value is exactly that text, otherwise a `BsonDecimal128` (rounded to 34 digits, a `BsonDouble` if the exponent is out of range); without them `BsonInt32`,
    * `BsonInt64`, or `BsonDecimal128` (rounded to 34 digits) beyond a `Long`.
    *
    * @throws IllegalArgumentException
    *   if the value is nested deeper than 100 levels or a number is out of the range of a `Double` (and a `Decimal128`)
    */
  private[mongodb] def fromJson(json: Json): BsonValue = convert(json, 0)

  private def convert(json: Json, depth: Int): BsonValue = {
    json.fold[BsonValue](
      BsonNull.VALUE,
      (b: Boolean) => BsonBoolean.valueOf(b),
      (n: io.circe.JsonNumber) => numberFromJson(n),
      (s: String) => new BsonString(s),
      (a: Vector[Json]) => {
        val level = nextDepth(depth)
        new BsonArray(a.map(convert(_, level)).asJava)
      },
      (o: io.circe.JsonObject) => {
        val level    = nextDepth(depth)
        val document = new BsonDocument()
        o.toIterable.foreach(
          entry => document.put(entry._1, convert(entry._2, level))
        )
        document
      }
    )
  }

  private def nextDepth(depth: Int): Int = {
    if (depth >= MaxDepth) throw new IllegalArgumentException(s"Document is nested deeper than $MaxDepth levels")
    depth + 1
  }

  private def numberFromJson(number: io.circe.JsonNumber): BsonValue = {
    val text = number.toString
    if (
      text.exists(
        ch => ch == '.' || ch == 'e' || ch == 'E'
      )
    ) {
      val double = checkedDouble(number, text)
      // JsonDouble.toString is Double.toString, so every BsonDouble written by toJson reads back as a BsonDouble
      if (java.lang.Double.toString(double) == text) new BsonDouble(double)
      else toDecimal128(text).getOrElse(new BsonDouble(double))
    }
    else {
      number.toLong match {
        case Some(long) => if (long >= Int.MinValue && long <= Int.MaxValue) new BsonInt32(long.toInt) else new BsonInt64(long)
        case None       => toDecimal128(text).getOrElse(new BsonDouble(checkedDouble(number, text)))
      }
    }
  }

  private def checkedDouble(number: io.circe.JsonNumber, text: String): Double = {
    val double = number.toDouble
    if (double.isInfinite) throw new IllegalArgumentException(s"Number $text is out of the range of a Double")
    double
  }

  private def toDecimal128(text: String): Option[BsonDecimal128] = {
    Try(new Decimal128(new java.math.BigDecimal(text).round(java.math.MathContext.DECIMAL128))).toOption.map(
      decimal => new BsonDecimal128(decimal)
    )
  }

  /** Shared decoder of `org.mongodb.scala.Document`: a JSON object, or the old form, a JSON string that contains the document. */
  private[json] def decodeDocument(c: HCursor): Decoder.Result[org.mongodb.scala.Document] = {
    c.value.fold[Decoder.Result[org.mongodb.scala.Document]](
      failure(c),
      (_: Boolean) => failure(c),
      (_: io.circe.JsonNumber) => failure(c),
      (s: String) => documentFromString(s, c),
      (_: Vector[Json]) => failure(c),
      (o: io.circe.JsonObject) => documentFromObject(o, c)
    )
  }

  private def documentFromObject(o: io.circe.JsonObject, c: HCursor): Decoder.Result[org.mongodb.scala.Document] = {
    try Right(new org.mongodb.scala.Document(fromJson(Json.fromJsonObject(o)).asDocument()))
    catch {
      case e: IllegalArgumentException => Left(DecodingFailure(s"Document: ${e.getMessage}", c.history))
    }
  }

  // the old form: BsonDocument.parse reads extended JSON and recurses, a very deep string must not end in a StackOverflowError
  private def documentFromString(s: String, c: HCursor): Decoder.Result[org.mongodb.scala.Document] = {
    try Right(new org.mongodb.scala.Document(BsonDocument.parse(s)))
    catch {
      case _: StackOverflowError => Left(DecodingFailure("Document: the string is nested too deeply", c.history))
      case NonFatal(e)           => Left(DecodingFailure(s"Document: ${e.getMessage}", c.history))
    }
  }

  private def failure(c: HCursor): Decoder.Result[org.mongodb.scala.Document] =
    Left(DecodingFailure(DecodingFailure.Reason.WrongTypeExpectation("object", c.value), c))
}
