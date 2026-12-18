package dev.mongocamp.driver.mongodb.json

import io.circe.jawn.parse
import io.circe.Json
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonInt32
import org.bson.BsonString
import org.bson.BsonValue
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
}
