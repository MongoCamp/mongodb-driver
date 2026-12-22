package dev.mongocamp.driver.mongodb.bson

import dev.mongocamp.driver.mongodb.Converter
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import java.util.Date
import scala.jdk.CollectionConverters._

class BsonConverterReferenceSuite extends munit.FunSuite {
  import BsonConverterPerformanceFixtures._
  import BsonConverterReference._

  private val mapCorpus: List[(String, AnyRef)] = List(
    "java.util.LinkedHashMap"     -> new java.util.LinkedHashMap[String, Any](Map[String, Any]("z" -> 1, "a" -> 2).asJava),
    "scala Map with two entries"  -> Map("b" -> 1, "a" -> 2),
    "scala Map with many entries" -> (1 to 20)
      .map(
        i => s"key$i" -> i
      )
      .toMap,
    "scala ListMap" -> scala.collection.immutable.ListMap("z" -> 1, "y" -> 2, "x" -> 3, "w" -> 4, "v" -> 5)
  )

  private val corpus: List[(String, AnyRef)] = mapCorpus ++ List(
    "object with module"               -> ObjectWithModule,
    "self referencing class"           -> new SelfRef,
    "inner class with outer reference" -> {
      val outer = new Outer
      new outer.Inner
    },
    "flat case class"               -> Flat(1, "flat", active = true, 2.5, Long.MaxValue),
    "nested with option"            -> Nested("n", Address("Berlin", Some("10115")), Some("nick"), None, List("a", "b"), Map("x" -> 1, "y" -> 2)),
    "nested with empty collections" -> Nested("n", Address("Hamburg", None), None, None, Nil, Map.empty),
    "dates"                         -> WithDates(
      new Date(1700000000000L),
      LocalDate.of(2024, 5, 1),
      LocalDateTime.of(2024, 5, 1, 10, 30, 15),
      Instant.ofEpochMilli(1700000000123L),
      ZonedDateTime.parse("2024-05-01T10:00:00+02:00[Europe/Berlin]"),
      new org.joda.time.DateTime(1700000000000L)
    ),
    "enums"                           -> WithEnums(DayOfWeek.FRIDAY, TimeUnit.SECONDS, Color.Green),
    "class with body vals"            -> new WithBodyVals(21),
    "case class with body val"        -> CaseWithBody(5),
    "plain class with private fields" -> new PlainPrivate(1, "b"),
    "java.util.Map" -> new java.util.LinkedHashMap[String, Any](Map[String, Any]("a" -> 1, "b" -> "two", "c" -> Flat(2, "in", active = false, 0.5, 3L)).asJava),
    "case class with java.util.Map" -> WithJavaMap("jm", new java.util.HashMap[String, Any](Map[String, Any]("k" -> 1, "l" -> List(1, 2)).asJava)),
    "scala Map of objects"          -> Map("a" -> Address("A", None), "b" -> Address("B", Some("1"))),
    "mixed collections"             -> Mixed(
      List(Flat(1, "a", active = true, 1.0, 1L), Flat(2, "b", active = false, 2.0, 2L)),
      Map("home" -> Address("H", None)),
      Some(Some(3)),
      Vector(Some("x"), None)
    ),
    "case class without fields" -> Singleton,
    "case class with one field" -> SingleCase(9),
    "twelve fields"             -> Twelve(1, "2", 3L, 4.0, true, "6", 7, 8L, "9", 10, 11.0, "12")
  )

  // classes with a lazy val are not part of the corpus: since Task 17 lazy vals and static fields are skipped on purpose, see BsonLazyValSuite
  corpus.foreach {
    case (name, value) =>
      test(s"characterization toBson equals the old reference for: $name") {
        assertSameAsReference(value, name)
      }
  }

  mapCorpus.foreach {
    case (name, value) =>
      test(s"characterization map key order equals the old reference for: $name") {
        val actual    = BsonConverter.toBson(value).asDocument().keySet().asScala.toList
        val reference = referenceToBson(value).asDocument().keySet().asScala.toList
        assertEquals(actual, reference, name)
      }
  }

  test("Converter.toDocument does not copy the converted document") {
    val document = new org.bson.BsonDocument("a", new org.bson.BsonInt32(1))
    assert(Converter.toDocument(document).toBsonDocument eq document)
  }

  test("characterization the reference converts a flat case class to a document with its field names as keys and the id value") {
    val document = referenceToBson(Flat(1, "flat", active = true, 2.5, 3L)).asDocument()
    assertEquals(document.keySet().asScala.toSet, Set("id", "name", "active", "score", "big"))
    assertEquals(document.getInt32("id").getValue, 1)
  }

  test("characterization membersToMap keeps its result (public API)") {
    val map = ClassUtil.membersToMap(Flat(1, "flat", active = true, 2.5, 3L))
    assertEquals(map, Map[String, Any]("id" -> 1, "name" -> "flat", "active" -> true, "score" -> 2.5, "big" -> 3L))
  }

}
