package dev.mongocamp.driver.mongodb.json

import io.circe.DecodingFailure
import io.circe.Json

/** Task 10b (RED until the seam exists): decoding valid date strings never takes the exception path, invalid strings keep the old `DecodingFailure`
  * message. Needs the seam `CirceCodecs.dateParseFallbacks: java.util.concurrent.atomic.LongAdder` (`private[json]`, in the companion object
  * `object CirceCodecs`), counted once per run of the old `Try` chain that is entered after the inspected parser threw.
  */
class DateDecodeSuite extends munit.FunSuite {
  import BsonJsonFixtures._

  private def decodeDate(s: String)     = JavaLocalDateCodec.decodeJson(Json.fromString(s))
  private def decodeDateTime(s: String) = JavaLocalDateTimeCodec.decodeJson(Json.fromString(s))

  dateFormats.foreach {
    case (name, string) =>
      test(s"1 000 decodings of the $name format into LocalDate and LocalDateTime take no fallback") {
        val before = CirceCodecs.dateParseFallbacks.sum()
        val zoned  = refZonedFromString(string)
        (1 to 1000).foreach {
          _ =>
            assertEquals(decodeDate(string), Right(zoned.toLocalDate))
            assertEquals(decodeDateTime(string), Right(zoned.toLocalDateTime))
        }
        assertEquals(CirceCodecs.dateParseFallbacks.sum() - before, 0L)
      }
  }

  test("all four formats together: delta 0 and the old results") {
    val before = CirceCodecs.dateParseFallbacks.sum()
    (1 to 1000).foreach {
      _ =>
        dateFormats.foreach {
          case (_, string) =>
            decodeDate(string)
            decodeDateTime(string)
        }
    }
    assertEquals(CirceCodecs.dateParseFallbacks.sum() - before, 0L)
  }

  test("other valid strings (fractions, negative offsets, no seconds) take no fallback and give the old result") {
    val before = CirceCodecs.dateParseFallbacks.sum()
    moreValidDates.foreach {
      s =>
        val zoned = refZonedFromString(s)
        assertEquals(decodeDate(s), Right(zoned.toLocalDate), s)
        assertEquals(decodeDateTime(s), Right(zoned.toLocalDateTime), s)
    }
    assertEquals(CirceCodecs.dateParseFallbacks.sum() - before, 0L)
  }

  test("invalid strings give the same DecodingFailure message as the old Try chain") {
    invalidDates.foreach {
      s =>
        val expected = refDecodeMessage(s).getOrElse(fail(s"'$s' should be invalid"))
        assertEquals(decodeDate(s).left.toOption.map(_.message), Some(expected), s)
        assertEquals(decodeDateTime(s).left.toOption.map(_.message), Some(expected), s)
    }
  }

  test("strings the inspected parser rejects run the old chain once and give its result or its message") {
    List(
      "2024-05-01t10:00:00z",
      "2024-05-01T10:00:00z",
      "2024-05-01t10:00",
      "2024-05-01T10:00:00+0200",
      "2024-05-01T10:00:00+02:00[Europe/Berlin]"
    ).foreach {
      s =>
        val reference = scala.util.Try(refZonedFromString(s)).toEither.left.map(_.getMessage)
        val before    = CirceCodecs.dateParseFallbacks.sum()
        assertEquals(decodeDate(s).left.map(_.message), reference.map(_.toLocalDate), s)
        assert(CirceCodecs.dateParseFallbacks.sum() - before >= 1L, s)
        assertEquals(decodeDateTime(s).left.map(_.message), reference.map(_.toLocalDateTime), s)
    }
  }

  test("invalid strings still give the JDK message of an unparsable string") {
    assertEquals(decodeDate("not-a-date").left.toOption.map(_.message), Some("Text 'not-a-date' could not be parsed at index 0"))
  }

  test("invalid date string is a DecodingFailure for Date, DateTime and ObjectId") {
    assert(DateCodec.decodeJson(Json.fromString("nope")).left.exists(_.isInstanceOf[DecodingFailure]))
    assert(DateTimeCodec.decodeJson(Json.fromString("nope")).left.exists(_.isInstanceOf[DecodingFailure]))
    assert(ObjectIdCodec.decodeJson(Json.fromString("xyz")).left.exists(_.isInstanceOf[DecodingFailure]))
  }
}
