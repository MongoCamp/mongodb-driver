package dev.mongocamp.driver.mongodb.database

import java.util.concurrent.TimeoutException
import munit.FunSuite

class MongoIndexSuite extends FunSuite {

  test("index read failure is propagated") {
    val failure = intercept[IllegalStateException](MongoIndex.convertIndexDocuments(throw new IllegalStateException("boom")))
    assertEquals(failure.getMessage, "boom")
  }

  test("index read timeout is propagated as TimeoutException") {
    intercept[TimeoutException](MongoIndex.convertIndexDocuments(throw new TimeoutException("timed out")))
  }

  test("hasIndexForField throws on timeout instead of returning false") {
    intercept[TimeoutException](MongoIndex.hasIndexForFieldInDocuments(throw new TimeoutException("timed out"), "name"))
  }

  test("index without key entry yields empty key map") {
    val list = MongoIndex.convertIndexDocuments(Seq(Map[String, Any]("name" -> "odd")))
    assertEquals(list.size, 1)
    assertEquals(list.head.name, "odd")
    assertEquals(list.head.keys, Map.empty[String, Any])
    assertEquals(list.head.fields, List.empty[String])
  }

  test("index documents are converted (characterization)") {
    val docs = Seq(Map[String, Any]("name" -> "name_1", "key" -> Map("name" -> 1), "v" -> 2))
    val list = MongoIndex.convertIndexDocuments(docs)
    assertEquals(list.map(_.name), List("name_1"))
    assertEquals(list.head.fields, List("name"))
    assert(MongoIndex.hasIndexForFieldInDocuments(docs, "name"))
    assert(!MongoIndex.hasIndexForFieldInDocuments(docs, "other"))
  }

}
