package dev.mongocamp.driver.mongodb

import dev.mongocamp.driver.mongodb.test.TestDatabase.provider
import java.util.UUID
import org.bson.BsonDocument
import org.mongodb.scala.Document

class FilterSuite extends munit.FunSuite {

  private val uuid1 = UUID.fromString("1c9b6e2a-3f4d-4c5e-8a7b-9d0e1f2a3b4c")
  private val uuid2 = UUID.fromString("2d0c7f3b-4a5e-4d6f-9b8c-0e1f2a3b4c5d")

  test("valueFilter converts single value with BsonConverter") {
    assertEquals(Filter.valueFilter("uuid", uuid1).toBsonDocument, BsonDocument.parse(s"""{"uuid": "$uuid1"}"""))

    val localDate = new org.joda.time.LocalDate(2024, 2, 29)
    val millis    = localDate.toDateTimeAtStartOfDay.getMillis
    assertEquals(Filter.valueFilter("date", localDate).toBsonDocument, BsonDocument.parse(s"""{"date": {"$$date": $millis}}"""))
  }

  test("valueFilter null matches null") {
    assertEquals(Filter.valueFilter("x", null).toBsonDocument, BsonDocument.parse("""{"x": null}"""))
  }

  test("valueFilter None equals null") {
    assertEquals(Filter.valueFilter("x", None).toBsonDocument, BsonDocument.parse("""{"x": null}"""))
  }

  test("valueFilter converts list values with BsonConverter") {
    assertEquals(Filter.valueFilter("uuid", List(uuid1, uuid2)).toBsonDocument, BsonDocument.parse(s"""{"uuid": {"$$in": ["$uuid1", "$uuid2"]}}"""))
  }

  test("valueFilter converts set values with BsonConverter") {
    assertEquals(Filter.valueFilter("uuid", Set(uuid1)).toBsonDocument, BsonDocument.parse(s"""{"uuid": {"$$in": ["$uuid1"]}}"""))
  }

  test("fieldComparisonFilter uses $expr") {
    assertEquals(Filter.fieldComparisonFilter("a", "b", ">").toBsonDocument, BsonDocument.parse("""{"$expr": {"$gt": ["$a","$b"]}}"""))
    assertEquals(Filter.fieldComparisonFilter("a.x", "b", "==").toBsonDocument, BsonDocument.parse("""{"$expr": {"$eq": ["$a.x","$b"]}}"""))
    assertEquals(Filter.fieldComparisonFilter("a", "b", "!==").toBsonDocument, BsonDocument.parse("""{"$expr": {"$ne": ["$a","$b"]}}"""))
    assertEquals(Filter.fieldComparisonFilter("a", "b", "lte").toBsonDocument, BsonDocument.parse("""{"$expr": {"$lte": ["$a","$b"]}}"""))
  }

  test("fieldComparisonFilter rejects unknown operator") {
    intercept[IllegalArgumentException](Filter.fieldComparisonFilter("a", "b", "; sleep(1000);"))
    intercept[IllegalArgumentException](Filter.fieldComparisonFilter("a", "b", "$gt"))
  }

  test("fieldComparisonFilter rejects JS in field names") {
    intercept[IllegalArgumentException](Filter.fieldComparisonFilter("a || true //", "b", "=="))
    intercept[IllegalArgumentException](Filter.fieldComparisonFilter("a", "b) || (1", "=="))
    List("", "$a", ".a", "a.", "a..b", "1a", "a\n", "a.\n", "a\r\n", "a ").foreach(
      n => intercept[IllegalArgumentException](Filter.fieldComparisonFilter(n, "b", "=="))
    )
  }

  test("fieldComparisonFilterJs rejects injection in operator and field names") {
    // fieldComparisonFilterJs is deprecated, the test pins its injection checks until removal
    intercept[IllegalArgumentException](Filter.fieldComparisonFilterJs("a", "b", "; sleep(1000);")): @annotation.nowarn("cat=deprecation")
    intercept[IllegalArgumentException](Filter.fieldComparisonFilterJs("a || true //", "b", "==")): @annotation.nowarn("cat=deprecation")
    intercept[IllegalArgumentException](Filter.fieldComparisonFilterJs("a", "b..c", "==")): @annotation.nowarn("cat=deprecation")
    List("a\n", "a.\n", "a\r\n", "a ").foreach(
      n => intercept[IllegalArgumentException](Filter.fieldComparisonFilterJs(n, "b", "=="))
    ): @annotation.nowarn("cat=deprecation")
    intercept[IllegalArgumentException](Filter.fieldComparisonFilterJs("a", "b", "eq")): @annotation.nowarn("cat=deprecation")
    assert(Filter.fieldComparisonFilterJs("a", "b", "<=").toBsonDocument.containsKey("$where")): @annotation.nowarn("cat=deprecation")
  }

  test("fieldComparisonFilter works against the database") {
    object DocsDao extends MongoDAO[Document](provider, "field-comparison-filter-test")
    DocsDao.drop().result()
    val pairs = List((1, 2), (3, 3), (5, 4), (7, 1), (2, 2))
    val docs  = pairs.map {
      case (a, b) => Document("a" -> a, "b" -> b)
    }
    DocsDao.insertMany(docs).result()
    try {
      val ops: List[(String, (Int, Int) => Boolean)] = List((">", _ > _), ("<", _ < _), ("==", _ == _), ("!=", _ != _), (">=", _ >= _), ("<=", _ <= _))
      ops.foreach {
        case (op, f) =>
          val expected = pairs.count {
            case (a, b) => f(a, b)
          }
          assertEquals(DocsDao.count(Filter.fieldComparisonFilter("a", "b", op)).result(), expected.toLong, op)
      }
    }
    finally DocsDao.drop().result()
  }
}
