package dev.mongocamp.driver.mongodb.json

import io.circe.Json

private case class ReviewMapHolder(m: Map[Int, String])

/** RED (I): non-String map keys are converted with toString instead of a ClassCastException. */
class ReviewMapKeySuite extends munit.FunSuite {

  test("encodeAnyToJson converts the keys of a Map[Int, String]") {
    assertEquals(CirceConverter.encodeAnyToJson(Map(1 -> "a")), Json.obj("1" -> Json.fromString("a")))
  }

  test("encodeAnyToJson converts the keys of a Map[Int, String] inside a case class") {
    assertEquals(CirceConverter.encodeAnyToJson(ReviewMapHolder(Map(1 -> "a"))), Json.obj("m" -> Json.obj("1" -> Json.fromString("a"))))
  }
}
