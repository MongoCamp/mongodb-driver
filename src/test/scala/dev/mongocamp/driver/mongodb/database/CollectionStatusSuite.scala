package dev.mongocamp.driver.mongodb.database

import org.mongodb.scala.bson.Document

/** RED: collection sizes are read as Long (#2). */
class CollectionStatusSuite extends munit.FunSuite {

  test("sizes over Int.MaxValue") {
    val status               = CollectionStatus(Document("count" -> 3000000000L, "totalIndexSize" -> 3000000000L, "avgObjSize" -> 3000000000L))
    val count: Long          = status.count
    val totalIndexSize: Long = status.totalIndexSize
    val avgObjSize: Long     = status.avgObjSize
    assertEquals(count, 3000000000L)
    assertEquals(totalIndexSize, 3000000000L)
    assertEquals(avgObjSize, 3000000000L)
  }

  test("indexSizes with mixed number types") {
    val status = CollectionStatus(Document("indexSizes" -> Document("a" -> 1, "b" -> 3000000000L)))
    assertEquals(status.indexSizes, Map("a" -> 1L, "b" -> 3000000000L))
    assertEquals(status.indexSizes.values.sum, 3000000001L)
    assertEquals(CollectionStatus(Document()).indexSizes, Map.empty[String, Long])
  }

  test("scaleFactor as Long or Double") {
    assertEquals(CollectionStatus(Document("scaleFactor" -> 1L)).scaleFactor, 1)
    assertEquals(CollectionStatus(Document("scaleFactor" -> 1.0)).scaleFactor, 1)
  }
}
