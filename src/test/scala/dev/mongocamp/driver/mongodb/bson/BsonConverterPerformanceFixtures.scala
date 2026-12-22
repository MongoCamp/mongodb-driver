package dev.mongocamp.driver.mongodb.bson

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import java.util.Date
import org.bson.BsonDocument
import org.bson.BsonValue
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.Document
import scala.collection.mutable
import scala.jdk.CollectionConverters._

private[bson] object BsonConverterPerformanceFixtures {

  final case class Flat(id: Int, name: String, active: Boolean, score: Double, big: Long)
  final case class Address(city: String, zip: Option[String])
  final case class Nested(name: String, address: Address, nick: Option[String], missing: Option[Int], tags: List[String], attributes: Map[String, Int])
  final case class WithDates(
    date: Date,
    localDate: LocalDate,
    localDateTime: LocalDateTime,
    instant: Instant,
    zoned: ZonedDateTime,
    joda: org.joda.time.DateTime
  )

  object Color extends Enumeration {
    val Red, Green = Value
  }
  final case class WithEnums(day: DayOfWeek, unit: TimeUnit, color: Color.Value)

  class WithBodyVals(x: Int) {
    val doubled: Int  = x * 2
    val label: String = "label" + x
    var counter: Long = 7L
  }
  final case class CaseWithBody(a: Int) {
    val inBody: String = "body" + a
  }

  class PlainPrivate(a: Int, b: String) {
    private val secret: Int      = a + 1
    private var changing: String = b
    def touch(): Unit            = changing = changing + "!"
  }

  final case class WithJavaMap(name: String, values: java.util.Map[String, Any])
  final case class Mixed(items: List[Flat], byName: Map[String, Address], opt: Option[Option[Int]], arr: Vector[Option[String]])

  final case class Twelve(
    f01: Int,
    f02: String,
    f03: Long,
    f04: Double,
    f05: Boolean,
    f06: String,
    f07: Int,
    f08: Long,
    f09: String,
    f10: Int,
    f11: Double,
    f12: String
  )

  object ObjectWithModule { val value = 1 }
  case object Singleton
  final case class SingleCase(value: Int)

  class SelfRef {
    val name: String  = "x"
    val self: SelfRef = this
  }

  // Inner has a $outer field that points to an Outer instance
  class Outer {
    val label: String = "outer"
    class Inner {
      val value: Int = 3
    }
  }

  final case class OneLookup(id: Int, name: String)

  // a unique class per test run of 50 classes: spelled out on purpose, no macros
  final case class Unique00(id: Int, name: String, tag00: Long)
  final case class Unique01(id: Int, name: String, tag01: Long)
  final case class Unique02(id: Int, name: String, tag02: Long)
  final case class Unique03(id: Int, name: String, tag03: Long)
  final case class Unique04(id: Int, name: String, tag04: Long)
  final case class Unique05(id: Int, name: String, tag05: Long)
  final case class Unique06(id: Int, name: String, tag06: Long)
  final case class Unique07(id: Int, name: String, tag07: Long)
  final case class Unique08(id: Int, name: String, tag08: Long)
  final case class Unique09(id: Int, name: String, tag09: Long)
  final case class Unique10(id: Int, name: String, tag10: Long)
  final case class Unique11(id: Int, name: String, tag11: Long)
  final case class Unique12(id: Int, name: String, tag12: Long)
  final case class Unique13(id: Int, name: String, tag13: Long)
  final case class Unique14(id: Int, name: String, tag14: Long)
  final case class Unique15(id: Int, name: String, tag15: Long)
  final case class Unique16(id: Int, name: String, tag16: Long)
  final case class Unique17(id: Int, name: String, tag17: Long)
  final case class Unique18(id: Int, name: String, tag18: Long)
  final case class Unique19(id: Int, name: String, tag19: Long)
  final case class Unique20(id: Int, name: String, tag20: Long)
  final case class Unique21(id: Int, name: String, tag21: Long)
  final case class Unique22(id: Int, name: String, tag22: Long)
  final case class Unique23(id: Int, name: String, tag23: Long)
  final case class Unique24(id: Int, name: String, tag24: Long)
  final case class Unique25(id: Int, name: String, tag25: Long)
  final case class Unique26(id: Int, name: String, tag26: Long)
  final case class Unique27(id: Int, name: String, tag27: Long)
  final case class Unique28(id: Int, name: String, tag28: Long)
  final case class Unique29(id: Int, name: String, tag29: Long)
  final case class Unique30(id: Int, name: String, tag30: Long)
  final case class Unique31(id: Int, name: String, tag31: Long)
  final case class Unique32(id: Int, name: String, tag32: Long)
  final case class Unique33(id: Int, name: String, tag33: Long)
  final case class Unique34(id: Int, name: String, tag34: Long)
  final case class Unique35(id: Int, name: String, tag35: Long)
  final case class Unique36(id: Int, name: String, tag36: Long)
  final case class Unique37(id: Int, name: String, tag37: Long)
  final case class Unique38(id: Int, name: String, tag38: Long)
  final case class Unique39(id: Int, name: String, tag39: Long)
  final case class Unique40(id: Int, name: String, tag40: Long)
  final case class Unique41(id: Int, name: String, tag41: Long)
  final case class Unique42(id: Int, name: String, tag42: Long)
  final case class Unique43(id: Int, name: String, tag43: Long)
  final case class Unique44(id: Int, name: String, tag44: Long)
  final case class Unique45(id: Int, name: String, tag45: Long)
  final case class Unique46(id: Int, name: String, tag46: Long)
  final case class Unique47(id: Int, name: String, tag47: Long)
  final case class Unique48(id: Int, name: String, tag48: Long)
  final case class Unique49(id: Int, name: String, tag49: Long)

  val uniqueFactories: Vector[Int => AnyRef] = Vector(
    i => Unique00(i, s"name$i", 0L),
    i => Unique01(i, s"name$i", 1L),
    i => Unique02(i, s"name$i", 2L),
    i => Unique03(i, s"name$i", 3L),
    i => Unique04(i, s"name$i", 4L),
    i => Unique05(i, s"name$i", 5L),
    i => Unique06(i, s"name$i", 6L),
    i => Unique07(i, s"name$i", 7L),
    i => Unique08(i, s"name$i", 8L),
    i => Unique09(i, s"name$i", 9L),
    i => Unique10(i, s"name$i", 10L),
    i => Unique11(i, s"name$i", 11L),
    i => Unique12(i, s"name$i", 12L),
    i => Unique13(i, s"name$i", 13L),
    i => Unique14(i, s"name$i", 14L),
    i => Unique15(i, s"name$i", 15L),
    i => Unique16(i, s"name$i", 16L),
    i => Unique17(i, s"name$i", 17L),
    i => Unique18(i, s"name$i", 18L),
    i => Unique19(i, s"name$i", 19L),
    i => Unique20(i, s"name$i", 20L),
    i => Unique21(i, s"name$i", 21L),
    i => Unique22(i, s"name$i", 22L),
    i => Unique23(i, s"name$i", 23L),
    i => Unique24(i, s"name$i", 24L),
    i => Unique25(i, s"name$i", 25L),
    i => Unique26(i, s"name$i", 26L),
    i => Unique27(i, s"name$i", 27L),
    i => Unique28(i, s"name$i", 28L),
    i => Unique29(i, s"name$i", 29L),
    i => Unique30(i, s"name$i", 30L),
    i => Unique31(i, s"name$i", 31L),
    i => Unique32(i, s"name$i", 32L),
    i => Unique33(i, s"name$i", 33L),
    i => Unique34(i, s"name$i", 34L),
    i => Unique35(i, s"name$i", 35L),
    i => Unique36(i, s"name$i", 36L),
    i => Unique37(i, s"name$i", 37L),
    i => Unique38(i, s"name$i", 38L),
    i => Unique39(i, s"name$i", 39L),
    i => Unique40(i, s"name$i", 40L),
    i => Unique41(i, s"name$i", 41L),
    i => Unique42(i, s"name$i", 42L),
    i => Unique43(i, s"name$i", 43L),
    i => Unique44(i, s"name$i", 44L),
    i => Unique45(i, s"name$i", 45L),
    i => Unique46(i, s"name$i", 46L),
    i => Unique47(i, s"name$i", 47L),
    i => Unique48(i, s"name$i", 48L),
    i => Unique49(i, s"name$i", 49L)
  )

  final case class CustomA(i: Int)
  final case class CustomB(i: Int)
  final case class CustomC(i: Int)
}

// The OLD algorithm, copied from AbstractConverterPlugin.objectToBson, the map cases of BsonConverter.toBson and
// ClassUtil.membersToMap (hash order through mutable.HashMap.toMap). It must never call or follow the new implementation.
private[bson] object BsonConverterReference extends munit.Assertions {
  private def referenceMembersToMap(v: AnyRef): Map[String, Any] = {
    val result = new mutable.HashMap[String, Any]()
    val clazz  = v.getClass
    clazz.getDeclaredFields.foreach {
      field =>
        val name = field.getName
        val real = clazz.getDeclaredField(name)
        real.setAccessible(true)
        result.+=(name -> real.get(v))
    }
    result.toMap
  }

  private def referenceObjectToBson(value: AnyRef): BsonValue = {
    val rawMap: Map[String, Any] = referenceMembersToMap(value)
    val map                      = rawMap.filter {
      // $outer is skipped since Task 17c (the new implementation skips it), everything else is the old behaviour
      case (k, v) => k != "MODULE$" && k != "$outer" && (v == null || !(v.asInstanceOf[AnyRef] eq value))
    }
    if (map.isEmpty && value.isInstanceOf[Product]) {
      BsonString(value.asInstanceOf[Product].productPrefix)
    }
    else {
      referenceToBson(map)
    }
  }

  // classes of this test are converted by reflection; everything else (strings, numbers, dates, enums ...) is unchanged leaf conversion
  private def isReflected(v: AnyRef): Boolean =
    v.getClass.getName.startsWith("dev.mongocamp.driver.mongodb.bson.BsonConverterPerformanceFixtures") && !v.isInstanceOf[java.lang.Enum[?]]

  def referenceToBson(value: Any): BsonValue =
    value match {
      case null                            => BsonNull()
      case bsonValue: BsonValue            => bsonValue
      case option: Option[_]               => if (option.isDefined) referenceToBson(option.get) else BsonNull()
      case map: scala.collection.Map[_, _] =>
        var doc = Document()
        map.keys.foreach {
          key =>
            val v = map(key)
            doc.+=(key.toString -> referenceToBson(v))
        }
        org.mongodb.scala.bson.BsonDocument(doc)
      case map: java.util.Map[_, _] =>
        var doc = Document()
        map.keySet().asScala.foreach {
          key =>
            val v = map.get(key)
            doc.+=(key.toString -> referenceToBson(v))
        }
        org.mongodb.scala.bson.BsonDocument(doc)
      case it: Iterable[_] =>
        org.mongodb.scala.bson.BsonArray.fromIterable(
          it.map(
            v => referenceToBson(v)
          )
        )
      case list: java.util.List[_] =>
        org.mongodb.scala.bson.BsonArray.fromIterable(
          list.asScala.map(
            v => referenceToBson(v)
          )
        )
      case v: AnyRef if isReflected(v) => referenceObjectToBson(v)
      case other                       => BsonConverter.toBson(other)
    }

  // key order independent view of a BsonValue
  def normalize(value: BsonValue): Any =
    value match {
      case d: BsonDocument =>
        d.asScala.map {
          case (k, v) => k -> normalize(v)
        }.toMap
      case a: org.bson.BsonArray => a.getValues.asScala.map(normalize).toList
      case other                 => other
    }

  // a value the old algorithm cannot convert must fail the same way with the new one
  def assertSameAsReference(value: AnyRef, clue: String): Unit = {
    val actual    = scala.util.Try(BsonConverter.toBson(value))
    val reference = scala.util.Try(referenceToBson(value))
    (actual, reference) match {
      case (scala.util.Success(a), scala.util.Success(r)) => assertEquals(normalize(a), normalize(r), clue)
      case (scala.util.Failure(a), scala.util.Failure(r)) => assertEquals(a.getClass.getName, r.getClass.getName, clue)
      case _                                              => fail(s"$clue: new $actual, reference $reference")
    }
  }
}
