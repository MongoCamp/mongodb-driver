package dev.mongocamp.driver.mongodb.bson

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.convert.JsonDateTimeConverter
import io.circe.parser.parse
import java.text.DateFormat
import java.text.FieldPosition
import java.text.ParsePosition
import java.time.format.DateTimeFormatter
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.Date
import org.bson.json.JsonMode
import org.bson.json.JsonWriterSettings
import org.mongodb.scala.Document

class JsonDateTimeConverterSuite extends munit.FunSuite {

  // expected format computed locally, so a RED run fails on assertions and not on a missing member
  private val expectedFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

  private def dateValue(ms: Long): String = {
    val json = Document("d" -> new Date(ms)).asPlainJson
    parse(json).toOption.flatMap(_.hcursor.get[String]("d").toOption).getOrElse(fail(s"no date string in $json"))
  }

  test("millis are kept") {
    val ms = Instant.parse("2025-12-20T10:15:30.123Z").toEpochMilli
    assertEquals(dateValue(ms), "2025-12-20T10:15:30.123Z")
  }

  test("zero millis are printed") {
    val ms = Instant.parse("2025-12-20T10:15:30Z").toEpochMilli
    assertEquals(dateValue(ms), "2025-12-20T10:15:30.000Z")
  }

  test("concurrent formatting is correct") {
    val threads  = 8
    val calls    = 2000
    val base     = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli
    val expected = (0 until threads * calls)
      .map(
        i => (base + i * 86400123L) -> expectedFormatter.format(Instant.ofEpochMilli(base + i * 86400123L))
      )
      .toMap
    val dates  = expected.keys.toVector
    val errors = new AtomicInteger(0)
    val pool   = Executors.newFixedThreadPool(threads)
    try {
      (0 until threads).foreach {
        t =>
          pool.submit(new Runnable {
            override def run(): Unit =
              dates.slice(t * calls, (t + 1) * calls).foreach {
                ms =>
                  val actual =
                    try dateValue(ms)
                    catch { case _: Throwable => null }
                  if (actual != expected(ms)) errors.incrementAndGet()
              }
          })
      }
    }
    finally {
      pool.shutdown()
      assert(pool.awaitTermination(2, TimeUnit.MINUTES))
    }
    assertEquals(errors.get(), 0)
  }

  test("a failing legacy DateFormat still yields valid JSON") {
    val failing = new DateFormat {
      override def format(date: Date, toAppendTo: StringBuffer, fieldPosition: FieldPosition): StringBuffer = throw new IllegalStateException("boom")
      override def parse(source: String, pos: ParsePosition): Date                                          = null
    }
    val ms = Instant.parse("2025-12-20T10:15:30.123Z").toEpochMilli
    // the constructor taking a DateFormat is deprecated, the test pins its behaviour until removal
    @annotation.nowarn("cat=deprecation")
    val settings = JsonWriterSettings.builder.dateTimeConverter(new JsonDateTimeConverter(failing)).outputMode(JsonMode.RELAXED).build()
    val json     = Document("d" -> new Date(ms)).toJson(settings)
    val parsed   = parse(json).fold(e => fail(s"invalid json: $json ($e)"), identity)
    assertEquals(parsed.hcursor.get[Long]("d").toOption, Some(ms))
  }
}
