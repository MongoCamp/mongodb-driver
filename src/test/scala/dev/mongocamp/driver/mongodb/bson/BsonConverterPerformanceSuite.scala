package dev.mongocamp.driver.mongodb.bson

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.bson.BsonValue
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.bson.BsonString
import scala.jdk.CollectionConverters._

class BsonConverterPerformanceSuite extends munit.FunSuite {
  import BsonConverterPerformanceFixtures._
  import BsonConverterReference._

  test("1 000 conversions of one class reflect exactly once") {
    val before = ClassUtil.reflectionLookups.get()
    (1 to 1000).foreach {
      i =>
        val doc = BsonConverter.toBson(OneLookup(i, s"name$i")).asDocument()
        assertEquals(doc.getInt32("id").getValue, i)
    }
    assertEquals(ClassUtil.reflectionLookups.get() - before, 1L)
  }

  test("16 threads converting 50 unique classes reflect each class once (bounded), share the cached fields and give single threaded results") {
    val threads      = 16
    val factories    = uniqueFactories
    val sampleValues = factories.zipWithIndex.map {
      case (f, n) => f(n + 1)
    }
    assertEquals(sampleValues.map(_.getClass).distinct.size, 50)

    // the old reference does not use the cache, so the counter is not touched before the concurrent run
    val expected = sampleValues.map(
      v => normalize(referenceToBson(v))
    )

    val before   = ClassUtil.reflectionLookups.get()
    val pool     = Executors.newFixedThreadPool(threads)
    val start    = new CountDownLatch(1)
    val finished = new CountDownLatch(threads)
    val failures = new java.util.concurrent.ConcurrentLinkedQueue[Throwable]()
    val results  = new java.util.concurrent.ConcurrentLinkedQueue[(Int, Any)]()
    val fields   = new java.util.concurrent.ConcurrentLinkedQueue[(Class[?], Array[java.lang.reflect.Field])]()
    try {
      (0 until threads).foreach {
        t =>
          pool.execute(
            () =>
              try {
                start.await()
                // every thread walks all classes, starting at a different offset to provoke races
                (0 until 50).foreach {
                  step =>
                    val n                       = (step + t * 3) % 50
                    results.add(n                       -> normalize(BsonConverter.toBson(factories(n)(n + 1))))
                    fields.add(sampleValues(n).getClass -> ClassUtil.cachedFields(sampleValues(n).getClass))
                }
              }
              catch { case e: Throwable => failures.add(e) }
              finally finished.countDown()
          )
      }
      start.countDown()
      assert(finished.await(60, TimeUnit.SECONDS), "threads did not finish")
    }
    finally pool.shutdownNow()
    assert(failures.isEmpty, s"thread failures: ${failures.asScala.toList}")

    val delta = ClassUtil.reflectionLookups.get() - before
    assert(delta >= 50L, s"expected at least one lookup per class, delta was $delta")
    assert(delta <= 800L, s"expected at most 800 lookups (a ClassValue may compute twice under a race), delta was $delta")

    assertEquals(results.size(), threads * 50)
    results.asScala.foreach {
      case (n, value) => assertEquals(value, expected(n), s"class $n")
    }

    // single threaded results afterwards (served from the cache) are equal as well
    sampleValues.zipWithIndex.foreach {
      case (v, n) => assertEquals(normalize(BsonConverter.toBson(v)), expected(n), s"class $n sequential")
    }

    // one cached Field array instance per class, identical for every call from every thread
    val byClass = fields.asScala.toList.groupBy(_._1)
    assertEquals(byClass.size, 50)
    byClass.foreach {
      case (clazz, entries) =>
        val first = entries.head._2
        assert(entries.forall(_._2 eq first), s"${clazz.getName}: cachedFields returned different array instances")
        assert(ClassUtil.cachedFields(clazz) eq first, s"${clazz.getName}: later lookup returned a different array instance")
    }
  }

  test("members returns the values in declaration order, without MODULE$ handling of the caller") {
    val members = ClassUtil.members(Flat(1, "flat", active = true, 2.5, 3L))
    assertEquals(members.toList, List[(String, Any)]("id" -> 1, "name" -> "flat", "active" -> true, "score" -> 2.5, "big" -> 3L))
  }

  test("characterization a map with 20 000 entries converts correctly (no timing assertion)") {
    val size   = 20000
    val scalaM = (1 to size)
      .map(
        i => s"key$i" -> i
      )
      .toMap
    val doc = BsonConverter.toBson(scalaM).asDocument()
    assertEquals(doc.size(), size)
    assertEquals(doc.getInt32("key1").getValue, 1)
    assertEquals(doc.getInt32("key10000").getValue, 10000)
    assertEquals(doc.getInt32(s"key$size").getValue, size)

    val javaM = new java.util.LinkedHashMap[String, Any]()
    (1 to size).foreach(
      i => javaM.put(s"key$i", s"v$i")
    )
    val javaDoc = BsonConverter.toBson(javaM).asDocument()
    assertEquals(javaDoc.size(), size)
    assertEquals(javaDoc.getString("key7").getValue, "v7")
    assertEquals(javaDoc.getString(s"key$size").getValue, s"v$size")
    // insertion order is iteration order for an ordered java map
    assertEquals(javaDoc.keySet().asScala.take(3).toList, List("key1", "key2", "key3"))
  }

  // relies on the JVM returning getDeclaredFields in declaration order (true for HotSpot/OpenJDK, not guaranteed by the spec)
  test("field order of a 12 field case class equals productElementNames") {
    val value    = Twelve(1, "2", 3L, 4.0, true, "6", 7, 8L, "9", 10, 11.0, "12")
    val document = BsonConverter.toBson(value).asDocument()
    assertEquals(document.keySet().asScala.toList, value.productElementNames.toList)
    assertEquals(document.keySet().asScala.size, 12)
  }

  test("a plugin evaluates customClassList at most once per class") {
    val evaluations = new AtomicInteger(0)
    val plugin      = new BaseConverterPlugin {
      override def customClassList: List[Class[?]] = {
        evaluations.incrementAndGet()
        List(classOf[CustomA])
      }
      override def toBson(value: Any): BsonValue =
        value match {
          case CustomA(i) => BsonString(s"custom$i")
          case _          => BsonNull()
        }
    }
    val original = BsonConverter.converterPlugin
    try {
      BsonConverter.converterPlugin = plugin
      val values: Vector[Any] = Vector(CustomA(1), CustomB(2), CustomC(3))
      (1 to 1000).foreach {
        i =>
          val value  = values(i % 3)
          val result = BsonConverter.toBson(value)
          value match {
            case CustomA(n) => assertEquals(result, BsonString(s"custom$n"))
            case CustomB(n) => assertEquals(result.asDocument().getInt32("i").getValue, n)
            case CustomC(n) => assertEquals(result.asDocument().getInt32("i").getValue, n)
            case _          => fail("unexpected value")
          }
      }
      // the list is read once per plugin instance (four classes reach hasCustomClass: CustomA, CustomB, CustomC and java.lang.Integer);
      // the bound of four stays as slack
      assert(evaluations.get() <= 4, s"customClassList was evaluated ${evaluations.get()} times")
    }
    finally BsonConverter.converterPlugin = original
  }
}
