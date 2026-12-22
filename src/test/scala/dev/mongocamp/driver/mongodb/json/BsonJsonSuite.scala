package dev.mongocamp.driver.mongodb.json

import io.circe.Json
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonInt32
import org.bson.BsonNull
import org.bson.BsonValue
import scala.jdk.CollectionConverters._

/** The direct BSON to JSON conversion equals the old `asMap` + `encodeMapStringAny` path (documents in nested arrays and non-finite `Decimal128` values are the
  * intended differences).
  */
class BsonJsonSuite extends munit.FunSuite {
  import BsonJsonFixtures._

  private lazy val generated: Vector[BsonDocument] = generatedDocuments()

  test("the corpus has 30 documents and the generator 500 deterministic ones") {
    assertEquals(corpus.size, 30)
    assertEquals(generated.size, 500)
    assertEquals(generatedDocuments().map(_.toJson), generated.map(_.toJson))
  }

  corpus.foreach {
    case (name, document) =>
      test(s"toJson equals the old path for '$name'") {
        assertEquals(canonical(BsonJson.toJson(document)), canonical(oldDocumentToJson(document)))
      }
  }

  test("toJson equals the old path for 500 generated documents") {
    generated.zipWithIndex.foreach {
      case (document, index) =>
        assertEquals(canonical(BsonJson.toJson(document)), canonical(oldDocumentToJson(document)), s"generated document $index: ${document.toJson}")
    }
  }

  test("object keys are in document order for the corpus") {
    corpus.foreach {
      case (name, document) =>
        assertEquals(jsonShape(BsonJson.toJson(document)), bsonShape(document), name)
    }
  }

  test("object keys are in document order for 500 generated documents") {
    generated.zipWithIndex.foreach {
      case (document, index) =>
        assertEquals(jsonShape(BsonJson.toJson(document)), bsonShape(document), s"generated document $index")
    }
  }

  test("every non-container value of the corpus converts like encodeAnyToJson(fromBson(value))") {
    corpus.foreach {
      case (name, document) =>
        document.entrySet().asScala.foreach {
          e =>
            val value: BsonValue = e.getValue
            if (!value.isDocument && !value.isArray) {
              assertEquals(canonical(BsonJson.toJson(value)), canonical(oldValueToJson(value)), s"$name ${e.getKey}")
            }
        }
    }
  }

  test("a top level array of scalars converts like encodeAnyToJson(fromBson(array))") {
    val scalars = corpus(24)._2.get("a")
    assertEquals(canonical(BsonJson.toJson(scalars)), canonical(oldValueToJson(scalars)))
  }

  test("the old path throws an ArithmeticException for decimal128 NaN and Infinity") {
    unconvertibleDecimals.foreach {
      case (name, value) =>
        intercept[ArithmeticException](oldDocumentToJson(new BsonDocument("v", value)))
        assert(name.nonEmpty)
    }
  }

  private val nonFiniteDecimals: List[(String, org.bson.BsonDecimal128, String)] =
    unconvertibleDecimals.map {
      case (name, value) => (name, value, value.getValue.toString)
    }

  private def bsonArrayOf(values: BsonValue*): BsonArray = new BsonArray(values.asJava)

  test("decimal128 NaN and the infinities are JSON strings") {
    assertEquals(nonFiniteDecimals.map(_._3), List("NaN", "Infinity", "-Infinity"))
    nonFiniteDecimals.foreach {
      case (_, value, text) =>
        assertEquals(BsonJson.toJson(value), Json.fromString(text))
        assertEquals(BsonJson.toJson(new BsonDocument("v", value)), Json.obj("v" -> Json.fromString(text)))
    }
  }

  test("decimal128 NaN and the infinities are JSON strings in an array and in a nested array") {
    nonFiniteDecimals.foreach {
      case (_, value, text) =>
        val s = Json.fromString(text)
        assertEquals(BsonJson.toJson(bsonArrayOf(new BsonInt32(1), value)), Json.arr(Json.fromInt(1), s))
        assertEquals(
          BsonJson.toJson(new BsonDocument("a", bsonArrayOf(bsonArrayOf(value, new BsonDocument("d", value))))),
          Json.obj("a" -> Json.arr(Json.arr(s, Json.obj("d" -> s))))
        )
    }
  }

  test("decimal128 NaN and the infinities in a Document are JSON strings for encodeAnyToJson and the Document codec") {
    nonFiniteDecimals.foreach {
      case (_, value, text) =>
        val document = org.mongodb.scala.Document(new BsonDocument("v", value))
        val expected = Json.obj("v" -> Json.fromString(text))
        assertEquals(CirceConverter.encodeAnyToJson(document), expected)
        assertEquals(CirceConverter.encodeAnyToJson(Map[String, Any]("d" -> document)), Json.obj("d" -> expected))
        assertEquals(new JsonConverter().toJson(document), expected.noSpaces)
    }
  }

  negativeZeroDecimals.foreach {
    case (name, value, scale) =>
      test(s"BsonJson writes the Decimal128 negative zero $name as a JSON number zero of scale $scale, also in arrays and documents") {
        def zeroOf(json: Json): BigDecimal = json.asNumber.flatMap(_.toBigDecimal).getOrElse(fail(s"not a number: ${json.noSpaces}"))
        val zero                           = zeroOf(BsonJson.toJson(value))
        assertEquals(zero.signum, 0)
        assertEquals(zero.scale, scale)
        assertEquals(BsonJson.toJson(value), Json.fromBigDecimal(BigDecimal(0).setScale(scale)))
        val inArray = BsonJson.toJson(bsonArrayOf(new BsonInt32(1), value)).asArray.get
        assertEquals(inArray.size, 2)
        assertEquals(zeroOf(inArray(1)).scale, scale)
        val inDocument = BsonJson.toJson(new BsonDocument("a", new BsonDocument("v", value))).hcursor.downField("a").downField("v").focus.get
        assertEquals(zeroOf(inDocument).signum, 0)
        assertEquals(zeroOf(inDocument).scale, scale)
      }
  }

  test("typed reads: the circe BigDecimal decoder gets the scale of a negative zero Decimal128 and of a zero with a large exponent") {
    List(("-0.000", 3), ("-0E+3", -3), ("0E+6111", -6111), ("-0E-6176", 6176)).foreach {
      case (text, scale) =>
        val json = BsonJson.toJson(new BsonDocument("v", new org.bson.BsonDecimal128(org.bson.types.Decimal128.parse(text)))).hcursor.downField("v").focus.get
        val read = io.circe.Decoder[BigDecimal].decodeJson(json).toOption.get
        assertEquals(read.signum, 0, text)
        assertEquals(read.scale, scale, text)
    }
  }

  // a document inside a nested array is a JSON object (the old path encoded it as {"underlying": "<BsonDocument.toString>"})
  private val xy                                              = Json.obj("x" -> Json.fromInt(1), "y" -> Json.fromString("s"))
  private val xOnly                                           = Json.obj("x" -> Json.fromInt(1))
  private val quirkDocumentsByName: Map[String, BsonDocument] = quirkDocuments.toMap

  test("a document inside an array inside an array is a JSON object") {
    assertEquals(BsonJson.toJson(quirkDocument), Json.obj("a" -> Json.arr(Json.arr(xy))))
  }

  test("a document in three nested arrays is a JSON object") {
    assertEquals(BsonJson.toJson(quirkDocumentsByName("a document in three nested arrays")), Json.obj("a" -> Json.arr(Json.arr(Json.arr(xOnly)))))
  }

  test("a document with an array in an array of a document converts the nested document to a JSON object") {
    val expected = Json.obj("a" -> Json.arr(Json.obj("k" -> Json.arr(Json.arr(xy)))))
    assertEquals(BsonJson.toJson(quirkDocumentsByName("a document with an array in an array of a document")), expected)
  }

  test("a top level array with a document inside converts the documents in nested arrays to JSON objects") {
    assertEquals(BsonJson.toJson(quirkArray), Json.arr(xOnly, Json.arr(Json.obj("y" -> Json.fromString("s")))))
  }

  test("object keys are in document order for the documents inside nested arrays") {
    jsonShapeEqualsBsonShape(quirkDocument)
    quirkDocuments.foreach(
      d => jsonShapeEqualsBsonShape(d._2)
    )
    jsonShapeEqualsBsonShape(quirkArray)
    jsonShapeEqualsBsonShape(unorderedNested)
  }

  private def unordered: BsonDocument =
    new BsonDocument("zeta", new BsonInt32(1))
      .append("alpha", new BsonInt32(2))
      .append("mid", new BsonInt32(3))
      .append("beta", new BsonInt32(4))
      .append("omega", new BsonInt32(5))

  private def unorderedNested: BsonDocument = new BsonDocument("a", bsonArrayOf(bsonArrayOf(unordered)))

  private def jsonShapeEqualsBsonShape(value: BsonValue): Unit = assertEquals(jsonShape(BsonJson.toJson(value)), bsonShape(value))

  test("the keys of a document with five keys inside a nested array keep their order") {
    val keys = BsonJson.toJson(unorderedNested).hcursor.downField("a").downN(0).downN(0).keys.map(_.toList)
    assertEquals(keys, Some(List("zeta", "alpha", "mid", "beta", "omega")))
  }

  test("encodeAnyToJson of a Document keeps the order of five keys") {
    val keys = CirceConverter.encodeAnyToJson(org.mongodb.scala.Document(unordered)).asObject.map(_.keys.toList)
    assertEquals(keys, Some(List("zeta", "alpha", "mid", "beta", "omega")))
    val inMap = CirceConverter.encodeAnyToJson(Map[String, Any]("d" -> org.mongodb.scala.Document(unordered))).hcursor.downField("d").keys.map(_.toList)
    assertEquals(inMap, Some(List("zeta", "alpha", "mid", "beta", "omega")))
  }

  test("mixed nested arrays keep their scalars next to the converted documents") {
    val inner    = new BsonArray(java.util.Arrays.asList[BsonValue](new BsonInt32(1), new BsonDocument("x", new BsonInt32(2)), BsonNull.VALUE))
    val document = new BsonDocument("a", new BsonArray(java.util.Arrays.asList[BsonValue](inner)))
    val expected = Json.obj("a" -> Json.arr(Json.arr(Json.fromInt(1), Json.obj("x" -> Json.fromInt(2)), Json.Null)))
    assertEquals(BsonJson.toJson(document), expected)
  }
}
