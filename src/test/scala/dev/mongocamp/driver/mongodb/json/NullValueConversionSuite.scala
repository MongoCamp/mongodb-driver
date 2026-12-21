package dev.mongocamp.driver.mongodb.json

import dev.mongocamp.driver.mongodb._
import io.circe.Json
import org.mongodb.scala.Document

class NullValueConversionSuite extends munit.FunSuite {

  test("encodeAnyToJson converts null to Json.Null on every Scala version") {
    assertEquals(CirceConverter.encodeAnyToJson(null), Json.Null)
  }

  test("getStringValue returns an empty string for a missing value on every Scala version") {
    assertEquals(Document("a" -> "x").getStringValue("missing"), "")
  }

}
