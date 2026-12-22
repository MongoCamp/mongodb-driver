package dev.mongocamp.driver.mongodb.json

import io.circe.Json
import scala.collection.immutable.ListMap

/** Task 10b (compiles against the old code, RED at runtime until L4 is implemented): `encodeAnyToJson` lists the fields of products in declaration order and
  * the entries of maps in map order (the old code used the hash order of `keySet`). No timing assertion.
  */
class JsonFieldOrderSuite extends munit.FunSuite {
  import BsonJsonFixtures._

  test("10 000 instances of a 20 field case class encode in declaration order with the old content") {
    (1 to 10000).foreach {
      i =>
        val instance = twentyFields(i)
        val json     = CirceConverter.encodeAnyToJson(instance)
        assertEquals(json.asObject.get.keys.toList, twentyFieldNames, s"instance $i")
        if (i % 97 == 0 || i <= 50) {
          assertEquals(canonical(json), canonical(refEncodeAnyToJson(instance)), s"instance $i")
        }
    }
  }

  test("the content of all 10 000 instances equals the old encoding") {
    val mismatches = (1 to 10000).filter(
      i => canonical(CirceConverter.encodeAnyToJson(twentyFields(i))) != canonical(refEncodeAnyToJson(twentyFields(i)))
    )
    assertEquals(mismatches, Vector.empty[Int])
  }

  test("a product inside collections keeps the declaration order too") {
    val json = CirceConverter.encodeAnyToJson(Map("list" -> List(twentyFields(1)), "opt" -> Some(twentyFields(2))))
    val list = json.hcursor.downField("list").downArray.focus.get
    val opt  = json.hcursor.downField("opt").focus.get
    assertEquals(list.asObject.get.keys.toList, twentyFieldNames)
    assertEquals(opt.asObject.get.keys.toList, twentyFieldNames)
  }

  test("a ListMap encodes in map order") {
    val keys = List("k9", "k1", "z", "a", "k5", "k3", "m", "b", "k7", "c", "y", "d")
    val map  = ListMap(
      keys.map(
        k => k -> (k.length: Any)
      )*
    )
    assertEquals(CirceConverter.encodeMapStringAny(map).asObject.get.keys.toList, keys)
    assertEquals(CirceConverter.encodeAnyToJson(map).asObject.get.keys.toList, keys)
  }

  test("a map with more than four entries encodes in its iteration order") {
    val map = (1 to 40)
      .map(
        i => s"key$i" -> (i: Any)
      )
      .toMap
    assertEquals(CirceConverter.encodeMapStringAny(map).asObject.get.keys.toList, map.keys.toList)
    assertEquals(canonical(CirceConverter.encodeMapStringAny(map)), canonical(refEncodeMapStringAny(map)))
  }

  test("an empty map encodes to an empty object") {
    assertEquals(CirceConverter.encodeMapStringAny(Map.empty), Json.obj())
  }

  test("a product with repeated (empty) field names keeps the first value like the old code") {
    val product = new UnnamedProduct(1, 2)
    assertEquals(CirceConverter.encodeAnyToJson(product), Json.obj("" -> Json.fromInt(1)))
    assertEquals(canonical(CirceConverter.encodeAnyToJson(product)), canonical(refEncodeAnyToJson(product)))
  }
}
