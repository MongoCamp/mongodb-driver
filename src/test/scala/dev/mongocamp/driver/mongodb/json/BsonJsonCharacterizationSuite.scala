package dev.mongocamp.driver.mongodb.json

import io.circe.Json
import java.time.Instant
import java.util.UUID
import org.bson.BsonValue
import scala.jdk.CollectionConverters._

/** Task 10a: pins the behaviour of the OLD pipeline (`asMap` -> `encodeMapStringAny` / `encodeAnyToJson`, `javaZonedDateTimeFromString`). Uses no new seams
  * and has to stay green before and after the implementation (content only, key order is not asserted here). `fromBson` is called live: since 4.0.0 it reads
  * a `Decimal128` negative zero as a zero (3.3.7 threw an `ArithmeticException`) and the references follow that.
  */
class BsonJsonCharacterizationSuite extends munit.FunSuite {
  import BsonJsonFixtures._

  private def field(json: Json, name: String): Json = json.hcursor.downField(name).focus.getOrElse(fail(s"no field $name in ${json.noSpaces}"))

  test("characterization: the corpus has 30 documents") {
    assertEquals(corpus.size, 30)
    assertEquals(corpus.map(_._1).distinct.size, 30)
  }

  corpus.foreach {
    case (name, document) =>
      test(s"characterization: the production path gives the same content as the copied old code for '$name'") {
        assertEquals(canonical(currentDocumentToJson(document)), canonical(oldDocumentToJson(document)))
      }
  }

  test("characterization: every document of the corpus converts to an object with the keys of the document") {
    corpus.foreach {
      case (name, document) =>
        val json = oldDocumentToJson(document)
        assert(json.isObject, name)
        assertEquals(json.asObject.get.keys.toSet, document.keySet().asScala.toSet, name)
    }
  }

  test("characterization: strings, booleans and integers") {
    val strings = oldDocumentToJson(corpus(1)._2)
    assertEquals(field(strings, "a"), Json.fromString(""))
    assertEquals(field(strings, "d"), Json.fromString("umlaut \u00e4\u00f6\u00fc emoji \ud83d\ude00"))
    assertEquals(field(oldDocumentToJson(corpus(2)._2), "t"), Json.True)
    val ints = oldDocumentToJson(corpus(3)._2)
    assertEquals(field(ints, "min"), Json.fromInt(Int.MinValue))
    assertEquals(field(ints, "max"), Json.fromInt(Int.MaxValue))
    val longs = oldDocumentToJson(corpus(4)._2)
    assertEquals(field(longs, "max"), Json.fromLong(Long.MaxValue))
    assertEquals(field(longs, "min"), Json.fromLong(Long.MinValue))
  }

  test("characterization: NaN and Infinity doubles become null") {
    val json = oldDocumentToJson(corpus(6)._2)
    assertEquals(field(json, "nan"), Json.Null)
    assertEquals(field(json, "inf"), Json.Null)
    assertEquals(field(json, "ninf"), Json.Null)
    assertEquals(field(oldDocumentToJson(corpus(5)._2), "a"), Json.fromDoubleOrNull(1.5))
  }

  test("characterization: decimal128 becomes a big decimal number, also for the extreme values") {
    val json = oldDocumentToJson(corpus(7)._2)
    assertEquals(field(json, "a"), Json.fromBigDecimal(BigDecimal("1.5")))
    assertEquals(field(json, "b"), Json.fromBigDecimal(BigDecimal("-123456789.123456789")))
    val big = oldDocumentToJson(corpus(8)._2)
    assertEquals(field(big, "max"), Json.fromBigDecimal(BigDecimal("9.999999999999999999999999999999999E+6144")))
    assertEquals(field(big, "tiny"), Json.fromBigDecimal(BigDecimal("1E-6176")))
    assertEquals(field(big, "digits"), Json.fromBigDecimal(BigDecimal("1234567890123456789012345678901234")))
  }

  test("characterization: decimal128 NaN and Infinity throw an ArithmeticException") {
    unconvertibleDecimals.foreach {
      case (name, value) =>
        intercept[ArithmeticException](oldValueToJson(value))
        intercept[ArithmeticException](oldWrapped(value))
        assert(name.nonEmpty)
    }
  }

  test("characterization: the 3.3.7 call new BigDecimal(d.bigDecimalValue()) threw for a negative zero (fromBson read it like this up to 3.3.7)") {
    negativeZeroDecimals.foreach {
      case (_, value, _) =>
        intercept[ArithmeticException](new scala.math.BigDecimal(value.getValue.bigDecimalValue()))
    }
  }

  test("characterization: object id becomes its hex string") {
    val json = oldDocumentToJson(corpus(9)._2)
    assertEquals(field(json, "_id"), Json.fromString("507f1f77bcf86cd799439011"))
    assertEquals(field(json, "other"), Json.fromString("000000000000000000000000"))
  }

  test("characterization: dates at epoch and negative millis become Instant strings") {
    val json = oldDocumentToJson(corpus(10)._2)
    assertEquals(field(json, "epoch"), Json.fromString("1970-01-01T00:00:00Z"))
    assertEquals(field(json, "minus1"), Json.fromString("1969-12-31T23:59:59.999Z"))
    assertEquals(field(json, "plus1"), Json.fromString("1970-01-01T00:00:00.001Z"))
    assertEquals(field(json, "minusDay"), Json.fromString("1969-12-31T00:00:00Z"))
    assertEquals(field(json, "fraction"), Json.fromString("2024-05-01T10:00:00.123Z"))
    val extreme = oldDocumentToJson(corpus(11)._2)
    assertEquals(field(extreme, "min"), Json.fromString(Instant.ofEpochMilli(Long.MinValue).toString))
    assertEquals(field(extreme, "max"), Json.fromString(Instant.ofEpochMilli(Long.MaxValue).toString))
  }

  test("characterization: a timestamp is converted as a Date of its seconds interpreted as millis (kept bug-compatible)") {
    val json = oldDocumentToJson(corpus(12)._2)
    assertEquals(field(json, "a"), Json.fromString(Instant.ofEpochMilli(1700000000L).toString))
    assertEquals(field(json, "b"), Json.fromString("1970-01-01T00:00:00Z"))
    assertEquals(field(json, "c"), Json.fromString(Instant.ofEpochMilli(Int.MaxValue.toLong).toString))
  }

  test("characterization: null stays null") {
    val json = oldDocumentToJson(corpus(13)._2)
    assertEquals(field(json, "n"), Json.Null)
    assertEquals(field(json, "x"), Json.fromInt(1))
    assertEquals(json.asObject.get.size, 3)
  }

  test("characterization: generic binary is encoded with the toString of the byte array, uuid subtypes as uuid strings") {
    val binary = oldDocumentToJson(corpus(14)._2)
    assert(field(binary, "b").asString.exists(_.startsWith("[B@")), binary.noSpaces)
    assertEquals(field(oldDocumentToJson(corpus(15)._2), "u"), Json.fromString(fixedUuid.toString))
    val legacy = oldDocumentToJson(corpus(16)._2)
    assertEquals(field(legacy, "u"), Json.fromString(fixedUuid.toString))
    // C# legacy bytes carry the same subtype 3 and are decoded as JAVA_LEGACY, so the uuid differs from the stored one
    val csharpAsJava = new org.bson.BsonBinary(fixedUuid, org.bson.UuidRepresentation.C_SHARP_LEGACY).asUuid(org.bson.UuidRepresentation.JAVA_LEGACY)
    assertEquals(field(legacy, "c"), Json.fromString(csharpAsJava.toString))
    assertEquals(csharpAsJava.toString, "12d3e89b-123e-4567-0040-1714664256a4")
    val other = oldDocumentToJson(corpus(17)._2)
    assert(field(other, "md5").asString.exists(_.startsWith("[B@")), other.noSpaces)
  }

  test("characterization: regular expressions keep only the pattern") {
    val json = oldDocumentToJson(corpus(18)._2)
    assertEquals(field(json, "r"), Json.fromString("^a.*b$"))
    assertEquals(field(json, "plain"), Json.fromString("x"))
  }

  test("characterization: symbol, min/max key, javascript, db pointer and undefined fall back to BsonValue.toString") {
    List(19, 20, 21, 22).foreach {
      index =>
        val (name, document) = corpus(index)
        val json             = oldDocumentToJson(document)
        document.keySet().asScala.foreach {
          key =>
            assertEquals(field(json, key), Json.fromString(document.get(key).toString), s"$name $key")
        }
    }
  }

  test("characterization: nested documents and arrays keep their structure") {
    val nested = oldDocumentToJson(corpus(23)._2)
    assertEquals(
      canonical(field(nested, "a")),
      Json.obj("b" -> Json.obj("c" -> Json.obj("d" -> Json.fromInt(1), "e" -> Json.obj())), "f" -> Json.fromString("x"))
    )
    assertEquals(field(nested, "g"), Json.obj("h" -> Json.Null))
    val scalars = oldDocumentToJson(corpus(24)._2)
    assertEquals(
      field(scalars, "a"),
      Json.arr(
        Json.fromInt(1),
        Json.fromString("two"),
        Json.fromDoubleOrNull(3.5),
        Json.True,
        Json.Null,
        Json.fromLong(5L),
        Json.fromString("1970-01-01T00:00:00Z"),
        Json.fromString("507f1f77bcf86cd799439011")
      )
    )
    val docs = oldDocumentToJson(corpus(25)._2)
    assertEquals(
      canonical(field(docs, "a")),
      Json.arr(
        Json.obj("x" -> Json.fromInt(1)),
        Json.obj("y" -> Json.arr(Json.fromInt(1), Json.fromInt(2))),
        Json.obj(),
        Json.obj("z" -> Json.obj("w" -> Json.fromString("deep")))
      )
    )
    val arrays = oldDocumentToJson(corpus(26)._2)
    assertEquals(field(arrays, "a"), Json.arr(Json.arr(Json.fromInt(1), Json.fromInt(2)), Json.arr(), Json.arr(Json.fromString("x"), Json.Null, Json.Null)))
  }

  test("characterization: empty documents and arrays, odd keys") {
    assertEquals(oldDocumentToJson(corpus(0)._2), Json.obj())
    val json = oldDocumentToJson(corpus(27)._2)
    assertEquals(field(json, "empty"), Json.arr())
    assertEquals(field(json, ""), Json.fromInt(1))
    assertEquals(field(json, "dotted.key"), Json.fromInt(2))
    assertEquals(field(json, "umlaut\u00e4"), Json.fromInt(3))
    assertEquals(field(json, "$dollar"), Json.fromInt(4))
    assertEquals(json.asObject.get.size, 12)
  }

  test("characterization: a realistic document") {
    val json = oldDocumentToJson(corpus(28)._2)
    assertEquals(field(json, "name"), Json.fromString("Jane Doe"))
    assertEquals(field(json, "balance"), Json.fromBigDecimal(BigDecimal("1234.56")))
    assertEquals(field(json, "born"), Json.fromString(Instant.ofEpochMilli(-300000000000L).toString))
    assertEquals(field(json, "nick"), Json.Null)
    assertEquals(canonical(field(json, "address")).hcursor.downField("geo").focus, Some(Json.arr(Json.fromDoubleOrNull(48.2), Json.fromDoubleOrNull(16.37))))
    assertEquals(field(json, "friends").asArray.map(_.size), Some(2))
  }

  test("characterization: a single leaf value through encodeAnyToJson(fromBson(value)) gives the same as inside a document") {
    corpus.foreach {
      case (name, document) =>
        document.entrySet().asScala.foreach {
          e =>
            val value: BsonValue = e.getValue
            if (!value.isDocument && !value.isArray && !value.isBinary) {
              assertEquals(canonical(oldValueToJson(value)), canonical(field(oldWrapped(value), "v")), s"$name ${e.getKey}")
            }
        }
    }
  }

  // characterizes the REFERENCE (old 3.3.7) path only, which keeps the bug on purpose. The new expectation (JSON objects) is in BsonJsonSuite.
  test("characterization: a document inside an array inside an array is NOT converted by the old asMap (Document is a Product: field 'underlying' holds BsonDocument.toString)") {
    val json  = oldDocumentToJson(quirkDocument)
    val inner = field(json, "a").asArray.get.head.asArray.get.head
    val bson  = quirkDocument.getArray("a").get(0).asArray().get(0).asDocument()
    assertEquals(inner, Json.obj("underlying" -> Json.fromString(bson.toString)))
    assertEquals(bson.toString, "{\"x\": 1, \"y\": \"s\"}")
  }

  test("characterization: Product encoding gives the 20 fields with the declared names") {
    val json = refEncodeAnyToJson(twentyFields(3))
    assertEquals(json.asObject.get.keys.toSet, twentyFieldNames.toSet)
    assertEquals(field(json, "alpha"), Json.fromString("alpha3"))
    assertEquals(field(json, "charlie"), Json.Null)
    assertEquals(field(json, "uniform"), Json.Null)
    assertEquals(field(json, "xray"), Json.arr(Json.fromInt(3), Json.fromInt(4)))
    assertEquals(canonical(CirceConverter.encodeAnyToJson(twentyFields(3))), canonical(json))
    assertEquals(canonical(CirceConverter.encodeAnyToJson(twentyFields(4))), canonical(refEncodeAnyToJson(twentyFields(4))))
  }

  test("characterization: Map encoding keeps the content of every entry") {
    val map = Map[String, Any]("a" -> 1, "b" -> "x", "c" -> List(1, 2), "d" -> Some(2L), "e" -> None, "f" -> Map("n" -> 1.5), "g" -> Set(1))
    val expected = Json.obj(
      "a" -> Json.fromInt(1),
      "b" -> Json.fromString("x"),
      "c" -> Json.arr(Json.fromInt(1), Json.fromInt(2)),
      "d" -> Json.fromLong(2L),
      "e" -> Json.Null,
      "f" -> Json.obj("n" -> Json.fromDoubleOrNull(1.5)),
      "g" -> Json.arr(Json.fromInt(1))
    )
    assertEquals(canonical(CirceConverter.encodeMapStringAny(map)), canonical(expected))
    assertEquals(canonical(refEncodeMapStringAny(map)), canonical(expected))
  }

  // ---------------------------------------------------------------- date decoding

  private val systemZone = java.time.ZoneId.systemDefault()

  private def decodeDate(s: String)     = JavaLocalDateCodec.decodeJson(Json.fromString(s))
  private def decodeDateTime(s: String) = JavaLocalDateTimeCodec.decodeJson(Json.fromString(s))

  test("characterization: the four formats decode into LocalDate and LocalDateTime like the old Try chain") {
    (dateFormats.map(_._2) ++ moreValidDates).foreach {
      s =>
        val zoned = refZonedFromString(s)
        assertEquals(decodeDate(s), Right(zoned.toLocalDate), s)
        assertEquals(decodeDateTime(s), Right(zoned.toLocalDateTime), s)
    }
  }

  test("characterization: fixed results of the four formats") {
    assertEquals(decodeDate("2024-05-01T10:00:00Z"), Right(java.time.OffsetDateTime.parse("2024-05-01T10:00:00Z").atZoneSameInstant(systemZone).toLocalDate))
    assertEquals(decodeDateTime("2024-05-01T10:00:00+02:00"), Right(java.time.OffsetDateTime.parse("2024-05-01T10:00:00+02:00").atZoneSameInstant(systemZone).toLocalDateTime))
    // local date time and local date are interpreted in the system zone and keep their wall clock value
    assertEquals(decodeDateTime("2024-05-01T10:00:00"), Right(java.time.LocalDateTime.of(2024, 5, 1, 10, 0, 0)))
    assertEquals(decodeDate("2024-05-01"), Right(java.time.LocalDate.of(2024, 5, 1)))
    assertEquals(decodeDateTime("2024-05-01"), Right(java.time.LocalDateTime.of(2024, 5, 1, 0, 0, 0)))
  }

  test("characterization: invalid date strings give a DecodingFailure with the message of the last fallback (LocalDate.parse)") {
    invalidDates.foreach {
      s =>
        val expected = refDecodeMessage(s).getOrElse(fail(s"'$s' should be invalid"))
        assertEquals(expected, localDateMessage(s), s)
        decodeDate(s) match {
          case Left(failure) => assertEquals(failure.message, expected, s)
          case other                          => fail(s"expected a DecodingFailure for '$s' but got $other")
        }
        decodeDateTime(s) match {
          case Left(failure) => assertEquals(failure.message, expected, s)
          case other                          => fail(s"expected a DecodingFailure for '$s' but got $other")
        }
    }
  }

  test("characterization: JDK message of an unparsable string") {
    // the old code ends with LocalDate.parse(s), so this is the text callers see
    assertEquals(decodeDate("not-a-date").left.toOption.map(_.message), Some("Text 'not-a-date' could not be parsed at index 0"))
  }

  private def localDateMessage(s: String): String = scala.util.Try(java.time.LocalDate.parse(s)).failed.get.getMessage
}
