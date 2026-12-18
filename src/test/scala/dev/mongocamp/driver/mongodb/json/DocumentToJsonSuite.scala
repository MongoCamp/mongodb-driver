package dev.mongocamp.driver.mongodb.json

import io.circe.jawn.parse
import io.circe.Json
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonInt32
import org.bson.BsonString
import org.bson.BsonValue
import org.bson.types.Decimal128
import org.mongodb.scala.Document

/** A `Document` value always becomes a JSON object, never `{"underlying": "<BsonDocument.toString>"}`, also inside a nested array. */
class DocumentToJsonSuite extends munit.FunSuite {

  private val document = Document("x" -> 1, "y" -> "s")
  private val expected = Json.obj("x" -> Json.fromInt(1), "y" -> Json.fromString("s"))

  private def nested(depth: Int, leaf: BsonValue): BsonValue = if (depth == 0) leaf else new BsonArray(java.util.Arrays.asList(nested(depth - 1, leaf)))

  test("encodeAnyToJson of a Document is a JSON object") {
    assertEquals(CirceConverter.encodeAnyToJson(document), expected)
  }

  test("encodeAnyToJson of a Document inside a List, a Seq, an Option and a Map is a JSON object") {
    assertEquals(CirceConverter.encodeAnyToJson(List(document)), Json.arr(expected))
    assertEquals(CirceConverter.encodeAnyToJson(Seq(Seq(document))), Json.arr(Json.arr(expected)))
    assertEquals(CirceConverter.encodeAnyToJson(Some(document)), expected)
    assertEquals(CirceConverter.encodeAnyToJson(Map[String, Any]("d" -> document)), Json.obj("d" -> expected))
    assertEquals(CirceConverter.encodeMapStringAny(Map[String, Any]("l" -> List(List(document)))), Json.obj("l" -> Json.arr(Json.arr(expected))))
  }

  test("encodeAnyToJson of a Product holding a Document keeps the Document as a JSON object") {
    assertEquals(CirceConverter.encodeAnyToJson(Tuple1(document)).asObject.flatMap(_.values.headOption), Some(expected))
  }

  test("toJson of a Document with a document in a nested array gives JSON objects") {
    val doc = Document(new BsonDocument("a", nested(2, new BsonDocument("x", new BsonInt32(1)).append("y", new BsonString("s")))))
    assertEquals(parse(new JsonConverter().toJson(doc)), Right(Json.obj("a" -> Json.arr(Json.arr(expected)))))
  }

  test("toJson of a Document with a document in three nested arrays gives JSON objects") {
    val doc = Document(new BsonDocument("a", nested(3, new BsonDocument("x", new BsonInt32(1)))))
    assertEquals(parse(new JsonConverter().toJson(doc)), Right(Json.obj("a" -> Json.arr(Json.arr(Json.arr(Json.obj("x" -> Json.fromInt(1))))))))
  }

  test("toJson of a Document with nested arrays of scalars is unchanged") {
    val doc = Document(new BsonDocument("a", nested(2, new BsonInt32(1))))
    assertEquals(parse(new JsonConverter().toJson(doc)), Right(Json.obj("a" -> Json.arr(Json.arr(Json.fromInt(1))))))
  }

  test("org.bson.Document codec writes java lists, Decimal128 and nested documents, keeping the key order") {
    val d = new org.bson.Document()
    List("k6", "k5", "k4", "k3", "k2", "k1").foreach(
      k => d.put(k, 1)
    )
    d.put("l", java.util.Arrays.asList(1, 2))
    d.put("dec", Decimal128.parse("1.5"))
    d.put("sub", new org.bson.Document("x", java.util.Arrays.asList(new org.bson.Document("y", 1))))
    val json = DocumentTowCodec.apply(d)
    assertEquals(json.asObject.map(_.keys.toList), Some(List("k6", "k5", "k4", "k3", "k2", "k1", "l", "dec", "sub")))
    assertEquals(json.hcursor.downField("l").focus, Some(Json.arr(Json.fromInt(1), Json.fromInt(2))))
    assertEquals(json.hcursor.downField("dec").focus, Some(Json.fromBigDecimal(BigDecimal("1.5"))))
    assertEquals(json.hcursor.downField("sub").downField("x").focus, Some(Json.arr(Json.obj("y" -> Json.fromInt(1)))))
  }

  test("org.bson.Document codec writes plain scalar values and a Scala List as JSON (the old codec wrapped every value as {\"value\": ...})") {
    val d = new org.bson.Document("a", 1).append("s", "x").append("sl", List(1, 2))
    assertEquals(DocumentTowCodec.apply(d), Json.obj("a" -> Json.fromInt(1), "s" -> Json.fromString("x"), "sl" -> Json.arr(Json.fromInt(1), Json.fromInt(2))))
  }

  test("org.bson.Document codec writes null and Decimal128 values") {
    val d = new org.bson.Document("n", null).append("dec", Decimal128.parse("-2.5")).append("nan", Decimal128.parse("NaN"))
    assertEquals(
      DocumentTowCodec.apply(d),
      Json.obj("n" -> Json.Null, "dec" -> Json.fromBigDecimal(BigDecimal("-2.5")), "nan" -> Json.fromString("NaN"))
    )
  }

  test("DocumentTowFormat of CirceSchema writes like the codec") {
    @annotation.nowarn("cat=deprecation")
    val schema = new CirceSchema {}
    val d = new org.bson.Document()
    List("k6", "k5", "k4", "k3", "k2", "k1").foreach(
      k => d.put(k, 1)
    )
    d.put("l", java.util.Arrays.asList(1, 2))
    d.put("sub", new org.bson.Document("x", java.util.Arrays.asList(new org.bson.Document("y", 1))))
    d.put("dec", Decimal128.parse("1.5"))
    val json = schema.DocumentTowFormat.apply(d)
    assertEquals(json, DocumentTowCodec.apply(d))
    assertEquals(json.asObject.map(_.keys.toList), Some(List("k6", "k5", "k4", "k3", "k2", "k1", "l", "sub", "dec")))
    assertEquals(json.hcursor.downField("sub").downField("x").focus, Some(Json.arr(Json.obj("y" -> Json.fromInt(1)))))
  }

  private val negativeZeros: List[(String, Decimal128, Int)] =
    List(("-0", Decimal128.NEGATIVE_ZERO, 0), ("-0.000", Decimal128.parse("-0.000"), 3), ("-0E+3", Decimal128.parse("-0E+3"), -3))

  private def assertZero(json: Option[Json], scale: Int): Unit = {
    val zero = json.flatMap(_.asNumber).flatMap(_.toBigDecimal).getOrElse(fail(s"not a number: $json"))
    assertEquals(zero.signum, 0)
    assertEquals(zero.scale, scale)
  }

  negativeZeros.foreach {
    case (name, value, scale) =>
      test(s"org.bson.Document codec and DocumentTowFormat write the Decimal128 negative zero $name as a JSON zero of scale $scale") {
        @annotation.nowarn("cat=deprecation")
        val schema = new CirceSchema {}
        val d = new org.bson.Document("v", value).append("l", java.util.Arrays.asList[Any](1, value)).append("sub", new org.bson.Document("v", value))
        List(DocumentTowCodec.apply(d), schema.DocumentTowFormat.apply(d)).foreach {
          json =>
            assertZero(json.hcursor.downField("v").focus, scale)
            assertZero(json.hcursor.downField("l").focus.flatMap(_.asArray).flatMap(_.lift(1)), scale)
            assertZero(json.hcursor.downField("sub").downField("v").focus, scale)
        }
      }

      test(s"scala Document with a BsonDecimal128 negative zero $name is a JSON zero of scale $scale") {
        val doc = Document(new BsonDocument("v", new org.bson.BsonDecimal128(value)))
        assertZero(CirceConverter.encodeAnyToJson(doc).hcursor.downField("v").focus, scale)
        assertZero(CirceConverter.encodeAnyToJson(Map[String, Any]("d" -> doc)).hcursor.downField("d").downField("v").focus, scale)
        val parsed = parse(new JsonConverter().toJson(doc)).toOption.get
        assertEquals(parsed.hcursor.downField("v").focus.flatMap(_.asNumber).flatMap(_.toBigDecimal).map(_.signum), Some(0))
      }
  }
}
