package dev.mongocamp.driver.mongodb.json

import io.circe.Decoder
import io.circe.Json
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import org.bson.BsonArray
import org.bson.BsonBoolean
import org.bson.BsonDecimal128
import org.bson.BsonDouble
import org.bson.BsonInt32
import org.bson.BsonInt64
import org.bson.BsonNull
import org.bson.BsonString
import org.mongodb.scala.Document
import scala.jdk.CollectionConverters._

class DocumentJsonDecodeSuite extends munit.FunSuite {

  private def parsed(json: String): Json = io.circe.parser.parse(json).toOption.get

  private def bson(decoder: Decoder[Document], json: Json): org.bson.BsonDocument = decoder.decodeJson(json).toOption.get.toBsonDocument

  private def schemaDecoder: Decoder[Document] = {
    @annotation.nowarn("cat=deprecation")
    val schema = new CirceSchema {}
    schema.DocumentOneFormat
  }

  private def roundTrip(document: Document): Json = BsonJson.toJson(document.toBsonDocument)

  private def checks(name: String, decoder: Decoder[Document]): Unit = {
    test(s"$name: a JSON object decodes to a Document with structural types") {
      val json = parsed("""{"a":1,"b":"x","c":{"d":[1,2.5,null,true]},"big":3000000000,"huge":12345678901234567890}""")
      val doc  = bson(decoder, json)
      assertEquals(doc.get("a"), new BsonInt32(1))
      assertEquals(doc.get("b"), new BsonString("x"))
      assertEquals(
        doc.get("c").asDocument().get("d"),
        new BsonArray(java.util.Arrays.asList(new BsonInt32(1), new BsonDouble(2.5), BsonNull.VALUE, BsonBoolean.TRUE))
      )
      assertEquals(doc.get("big"), new BsonInt64(3000000000L))
      assertEquals(doc.get("huge"), new BsonDecimal128(Decimal128.parse("12345678901234567890")))
      assertEquals(doc.keySet().asScala.toList, List("a", "b", "c", "big", "huge"))
    }

    test(s"$name: numbers at the Int and Long boundaries and beyond") {
      val json = parsed(
        """{"imax":2147483647,"imin":-2147483648,"over":2147483648,"under":-2147483649,"lmax":9223372036854775807,"lmin":-9223372036854775808,""" +
          """"lover":9223372036854775808,"f":0.5,"e":1.5E300,"toobig":1234567890123456789012345678901234567890}"""
      )
      val doc = bson(decoder, json)
      assertEquals(doc.get("imax"), new BsonInt32(Int.MaxValue))
      assertEquals(doc.get("imin"), new BsonInt32(Int.MinValue))
      assertEquals(doc.get("over"), new BsonInt64(Int.MaxValue.toLong + 1))
      assertEquals(doc.get("under"), new BsonInt64(Int.MinValue.toLong - 1))
      assertEquals(doc.get("lmax"), new BsonInt64(Long.MaxValue))
      assertEquals(doc.get("lmin"), new BsonInt64(Long.MinValue))
      assertEquals(doc.get("lover"), new BsonDecimal128(Decimal128.parse("9223372036854775808")))
      assertEquals(doc.get("f"), new BsonDouble(0.5))
      assertEquals(doc.get("e"), new BsonDouble(1.5e300))
      // 40 digits do not fit a Decimal128 (34 digits): the value is rounded to 34 digits
      assertEquals(
        doc.get("toobig"),
        new BsonDecimal128(new Decimal128(new java.math.BigDecimal("1234567890123456789012345678901234567890").round(java.math.MathContext.DECIMAL128)))
      )
    }

    test(s"$name: keys that look like extended JSON stay plain keys") {
      val doc = bson(decoder, Json.obj("$oid" -> Json.fromString("x"), "$date" -> Json.fromInt(1), "n" -> Json.obj("$numberLong" -> Json.fromString("5"))))
      assertEquals(doc.get("$oid"), new BsonString("x"))
      assertEquals(doc.get("$date"), new BsonInt32(1))
      assertEquals(doc.get("n").asDocument().get("$numberLong"), new BsonString("5"))
    }

    test(s"$name: round trip of a Document of strings, ints, doubles, booleans and nesting") {
      val doc = Document("s" -> "x", "i" -> 1, "d" -> 2.5, "t" -> true, "n" -> Document("l" -> List(1, 2)))
      assertEquals(decoder.decodeJson(roundTrip(doc)), Right(doc))
    }

    test(s"$name: ObjectId and Date become strings (the JSON carries no type)") {
      val doc  = Document("id" -> new ObjectId("507f1f77bcf86cd799439011"), "at" -> new java.util.Date(0L))
      val back = bson(decoder, roundTrip(doc))
      assertEquals(back.get("id"), new BsonString("507f1f77bcf86cd799439011"))
      assertEquals(back.get("at"), new BsonString("1970-01-01T00:00:00Z"))
    }

    test(s"$name: characterization: the old string form still decodes") {
      assertEquals(bson(decoder, Json.fromString("""{"a": 1}""")).get("a"), new BsonInt32(1))
    }

    test(s"$name: empty object, null and nested empty values") {
      assertEquals(bson(decoder, Json.obj()).size(), 0)
      val doc = bson(decoder, Json.obj("n" -> Json.Null, "o" -> Json.obj(), "a" -> Json.arr()))
      assertEquals(doc.get("n"), BsonNull.VALUE)
      assertEquals(doc.get("o").asDocument().size(), 0)
      assertEquals(doc.get("a").asArray().size(), 0)
    }

    test(s"$name: an invalid string and other JSON values are decoding failures, not exceptions") {
      assert(decoder.decodeJson(Json.fromString("not json")).isLeft)
      assert(decoder.decodeJson(Json.fromString("""{"a": """)).isLeft)
      assert(decoder.decodeJson(Json.fromInt(1)).isLeft)
      assert(decoder.decodeJson(Json.arr()).isLeft)
      assert(decoder.decodeJson(Json.Null).isLeft)
      assert(decoder.decodeJson(Json.True).isLeft)
    }
  }

  test("Option[Document] and List[Document] (implicit DocumentOneCodec)") {
    assertEquals(Decoder[Option[Document]].decodeJson(Json.Null), Right(None))
    assertEquals(Decoder[Option[Document]].decodeJson(Json.obj()), Right(Some(Document())))
    assertEquals(Decoder[List[Document]].decodeJson(Json.arr(Json.obj("a" -> Json.fromInt(1)), Json.obj())).map(_.size), Right(2))
    assertEquals(Decoder[List[Document]].decodeJson(Json.arr()), Right(Nil))
  }

  test("a Double with an integral value stays a BsonDouble after a round trip") {
    val doc  = Document("a" -> 2.0, "b" -> -3.0, "c" -> 1.5e300, "d" -> 1.0e20)
    val back = DocumentOneCodec.decodeJson(BsonJson.toJson(doc.toBsonDocument)).toOption.get.toBsonDocument
    assertEquals(back.get("a"), new BsonDouble(2.0))
    assertEquals(back.get("b"), new BsonDouble(-3.0))
    assertEquals(back.get("c"), new BsonDouble(1.5e300))
    assertEquals(back.get("d"), new BsonDouble(1.0e20))
  }

  test("a parsed 2.0 is a Double and a parsed 2 is an Int32") {
    val doc = bson(DocumentOneCodec, parsed("""{"a":2.0,"b":2,"c":2e0,"d":-0}"""))
    assertEquals(doc.get("a"), new BsonDouble(2.0))
    assertEquals(doc.get("b"), new BsonInt32(2))
    // the text 2e0 is not the text Double.toString gives (2.0), so the value is kept as a Decimal128
    assertEquals(doc.get("c"), new BsonDecimal128(Decimal128.parse("2")))
    assertEquals(doc.get("d"), new BsonInt32(0))
  }

  test("characterization: a Decimal128 is written as a JSON number and read back by its text") {
    val doc  = Document("whole" -> new BsonDecimal128(Decimal128.parse("12")), "fraction" -> new BsonDecimal128(Decimal128.parse("1.5")))
    val back = DocumentOneCodec.decodeJson(BsonJson.toJson(doc.toBsonDocument)).toOption.get.toBsonDocument
    assertEquals(back.get("whole"), new BsonInt32(12))
    assertEquals(back.get("fraction"), new BsonDouble(1.5))
  }

  private def decimal(text: String): BsonDecimal128 = new BsonDecimal128(new Decimal128(new java.math.BigDecimal(text)))

  private def nested(levels: Int): Json = (1 until levels).foldLeft(Json.obj("a" -> Json.fromInt(1)))(
    (inner, _) => Json.obj("a" -> inner)
  )

  private def nestedArrays(levels: Int): Json = (1 until levels).foldLeft(Json.arr(Json.fromInt(1)))(
    (inner, _) => Json.arr(inner)
  )

  test("every Double written by BsonJson reads back as a BsonDouble") {
    val values = List(2.0, -3.0, 1.0e20, 1.5e300, -0.0, 1.0e-7, 0.1, 1.0e7, 1.0e-3, 123456789.0, Double.MinPositiveValue, Double.MaxValue)
    values.foreach(
      value => {
        val back = DocumentOneCodec.decodeJson(BsonJson.toJson(new org.bson.BsonDocument("v", new BsonDouble(value)))).toOption.get.toBsonDocument
        assertEquals(back.get("v"), new BsonDouble(value), s"value $value")
      }
    )
  }

  test("number text to BSON type") {
    val doc = bson(
      DocumentOneCodec,
      parsed("""{"a":1.50,"b":12345.678901234567890,"c":1.5,"d":1E+3,"e":1e-400,"f":0.1234567890123456789012345678901234567890,"g":-0.0}""")
    )
    assertEquals(doc.get("a"), decimal("1.50"))
    assertEquals(doc.get("b"), decimal("12345.678901234567890"))
    assertEquals(doc.get("c"), new BsonDouble(1.5))
    assertEquals(doc.get("d"), decimal("1E+3"))
    assertEquals(doc.get("e"), decimal("1E-400"))
    assertEquals(
      doc.get("f"),
      new BsonDecimal128(new Decimal128(new java.math.BigDecimal("0.1234567890123456789012345678901234567890").round(java.math.MathContext.DECIMAL128)))
    )
    assertEquals(doc.get("g"), new BsonDouble(-0.0))
  }

  test("a Decimal128 is read back by its text") {
    val written = new org.bson.BsonDocument("a", decimal("1.50")).append("b", decimal("1.5")).append("c", decimal("12")).append("d", decimal("1E+3"))
    val back    = DocumentOneCodec.decodeJson(BsonJson.toJson(written)).toOption.get.toBsonDocument
    assertEquals(back.get("a"), decimal("1.50"))
    assertEquals(back.get("b"), new BsonDouble(1.5))
    assertEquals(back.get("c"), new BsonInt32(12))
    assertEquals(back.get("d"), decimal("1E+3"))
  }

  test("a Decimal128 of NaN or an infinity is written as a string and read back as a string") {
    val written = new org.bson.BsonDocument("a", new BsonDecimal128(Decimal128.NaN)).append("b", new BsonDecimal128(Decimal128.POSITIVE_INFINITY))
    val back    = DocumentOneCodec.decodeJson(BsonJson.toJson(written)).toOption.get.toBsonDocument
    assertEquals(back.get("a"), new BsonString("NaN"))
    assertEquals(back.get("b"), new BsonString("Infinity"))
  }

  test("numbers beyond the Double range are decoding failures") {
    assert(DocumentOneCodec.decodeJson(Json.obj("a" -> parsed("1e400"))).isLeft)
    assert(DocumentOneCodec.decodeJson(Json.obj("a" -> parsed("-1e400"))).isLeft)
    val message = DocumentOneCodec.decodeJson(Json.obj("a" -> parsed("1e400"))).left.toOption.get.getMessage
    assert(message.contains("1e400"), message)
  }

  test("an integer beyond the Decimal128 exponent range is a decoding failure, not an exception") {
    val huge = "1" + "0" * 7000
    assert(DocumentOneCodec.decodeJson(Json.obj("a" -> parsed(huge))).isLeft)
  }

  test("documents and arrays nest up to 100 levels") {
    assert(DocumentOneCodec.decodeJson(nested(100)).isRight)
    assert(DocumentOneCodec.decodeJson(nested(101)).isLeft)
    assert(DocumentOneCodec.decodeJson(Json.obj("a" -> nestedArrays(99))).isRight)
    assert(DocumentOneCodec.decodeJson(Json.obj("a" -> nestedArrays(100))).isLeft)
    val message = DocumentOneCodec.decodeJson(nested(101)).left.toOption.get.getMessage
    assert(message.contains("100"), message)
  }

  test("a very deep old string form is a decoding failure, not a StackOverflowError") {
    val depth = 200000
    assert(DocumentOneCodec.decodeJson(Json.fromString("""{"a":""" * depth)).isLeft)
  }

  test("characterization: the old string form still reads extended JSON, the object form does not") {
    val fromString = bson(DocumentOneCodec, Json.fromString("""{"x":{"$oid":"507f1f77bcf86cd799439011"}}"""))
    assertEquals(fromString.get("x"), new org.bson.BsonObjectId(new ObjectId("507f1f77bcf86cd799439011")))
    val fromObject = bson(DocumentOneCodec, parsed("""{"x":{"$oid":"507f1f77bcf86cd799439011"}}"""))
    assertEquals(fromObject.get("x").asDocument().get("$oid"), new BsonString("507f1f77bcf86cd799439011"))
  }

  test("the failure of a JSON value that is no object names the expected type") {
    val message = DocumentOneCodec.decodeJson(Json.fromInt(1)).left.toOption.get.getMessage
    assert(message.contains("object"), message)
  }

  checks("DocumentOneCodec", DocumentOneCodec)
  checks("DocumentOneFormat (deprecated CirceSchema)", schemaDecoder)
}
