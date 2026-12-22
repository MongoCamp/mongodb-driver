package dev.mongocamp.driver.mongodb.json

import dev.mongocamp.driver.mongodb.json.model.Status
import io.circe.Json
import java.util.UUID
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import org.bson.BsonArray
import org.bson.BsonBinary
import org.bson.BsonBoolean
import org.bson.BsonDateTime
import org.bson.BsonDbPointer
import org.bson.BsonDecimal128
import org.bson.BsonDocument
import org.bson.BsonDouble
import org.bson.BsonInt32
import org.bson.BsonInt64
import org.bson.BsonJavaScript
import org.bson.BsonJavaScriptWithScope
import org.bson.BsonMaxKey
import org.bson.BsonMinKey
import org.bson.BsonNull
import org.bson.BsonObjectId
import org.bson.BsonRegularExpression
import org.bson.BsonString
import org.bson.BsonSymbol
import org.bson.BsonTimestamp
import org.bson.BsonUndefined
import org.bson.UuidRepresentation

class EncodeAnyToJsonSuite extends munit.FunSuite {

  test("encodeAnyToJson converts Enumeration values to strings") {
    assertEquals(encodeAnyToJson(Status.ACTIVE), Json.fromString("ACTIVE"))
    assertEquals(encodeAnyToJson(Some(Status.ACTIVE)), Json.fromString("ACTIVE"))
    assertEquals(encodeAnyToJson(List(Status.ACTIVE, Status.INACTIVE)), Json.arr(Json.fromString("ACTIVE"), Json.fromString("INACTIVE")))
    assertEquals(encodeAnyToJson(Map("s" -> Status.ACTIVE)), Json.obj("s" -> Json.fromString("ACTIVE")))
  }

  test("encodeAnyToJson converts arrays and binary data to JSON arrays") {
    assertEquals(encodeAnyToJson(Array[Byte](1, -2)), Json.arr(Json.fromInt(1), Json.fromInt(-2)))
    assertEquals(encodeAnyToJson(Array("a", "b")), Json.arr(Json.fromString("a"), Json.fromString("b")))
  }

  test("encodeAnyToJson converts unknown types with toString") {
    val unknown = new Object {
      override def toString: String = "unknown value"
    }
    assertEquals(encodeAnyToJson(unknown), Json.fromString("unknown value"))
    assertEquals(encodeAnyToJson(Map("value" -> unknown)), Json.obj("value" -> Json.fromString("unknown value")))
  }

  test("encodeAnyToJson converts other numbers to numbers") {
    assertEquals(encodeAnyToJson(5.toShort), Json.fromInt(5))
    assertEquals(encodeAnyToJson(5.toByte), Json.fromInt(5))
    assertEquals(encodeAnyToJson(new java.math.BigDecimal("1.5")), Json.fromBigDecimal(BigDecimal("1.5")))
    assertEquals(encodeAnyToJson(java.math.BigInteger.TEN), Json.fromBigInt(BigInt(10)))
  }

  test("a raw BsonDocument is a JSON object, also as a Map value") {
    val d        = new BsonDocument("a", new BsonInt32(1)).append("o", new BsonObjectId(new ObjectId("507f1f77bcf86cd799439011")))
    val expected = Json.obj("a" -> Json.fromInt(1), "o" -> Json.fromString("507f1f77bcf86cd799439011"))
    assertEquals(encodeAnyToJson(d), expected)
    assertEquals(encodeAnyToJson(Map[String, Any]("d" -> d)), Json.obj("d" -> expected))
  }

  test("a raw BsonArray is a JSON array") {
    val a = new BsonArray(java.util.Arrays.asList(new BsonString("x"), new BsonDocument("b", new BsonInt64(2L))))
    assertEquals(encodeAnyToJson(a), Json.arr(Json.fromString("x"), Json.obj("b" -> Json.fromLong(2L))))
  }

  test("raw scalar BsonValues are converted") {
    assertEquals(encodeAnyToJson(new BsonInt32(7)), Json.fromInt(7))
    assertEquals(encodeAnyToJson(new BsonString("s")), Json.fromString("s"))
    assertEquals(encodeAnyToJson(BsonBoolean.TRUE), Json.True)
    assertEquals(encodeAnyToJson(BsonNull.VALUE), Json.Null)
    assertEquals(encodeAnyToJson(new BsonDateTime(0L)), Json.fromString("1970-01-01T00:00:00Z"))
    assertEquals(encodeAnyToJson(new BsonDouble(1.5)), Json.fromDoubleOrNull(1.5))
    assertEquals(encodeAnyToJson(new BsonDouble(Double.NaN)), Json.Null)
  }

  test("unknown raw BsonValues keep the toString fallback without endless recursion, a BsonBinary is a JSON number array") {
    val js = new BsonJavaScript("x = 1")
    assertEquals(encodeAnyToJson(js), Json.fromString(js.toString))
    val sym = new BsonSymbol("s")
    assertEquals(encodeAnyToJson(Map[String, Any]("v" -> sym)), Json.obj("v" -> Json.fromString(sym.toString)))
    assertEquals(encodeAnyToJson(Map[String, Any]("v" -> js)), Json.obj("v" -> Json.fromString(js.toString)))
    val numbers = Json.arr(Json.fromInt(1), Json.fromInt(2), Json.fromInt(3))
    assertEquals(encodeAnyToJson(new BsonBinary(Array[Byte](1, 2, 3))), numbers)
    assertEquals(encodeAnyToJson(Map[String, Any]("v" -> new BsonBinary(Array[Byte](1, 2, 3)))), Json.obj("v" -> numbers))
  }

  test("a mutable Document is a JSON object") {
    val d = org.mongodb.scala.bson.collection.mutable.Document("a" -> 1, "b" -> "x")
    assertEquals(encodeAnyToJson(d), Json.obj("a" -> Json.fromInt(1), "b" -> Json.fromString("x")))
  }

  test("a Decimal128 is a JSON number") {
    assertEquals(encodeAnyToJson(Decimal128.parse("1.5")), Json.fromBigDecimal(BigDecimal("1.5")))
    assertEquals(encodeAnyToJson(Map[String, Any]("d" -> Decimal128.parse("-2"))), Json.obj("d" -> Json.fromBigDecimal(BigDecimal("-2"))))
  }

  test("java.util.List, java.util.Map and arrays are JSON arrays and objects, nested") {
    assertEquals(
      encodeAnyToJson(java.util.Arrays.asList[Any](1, "a", java.util.Arrays.asList(2))),
      Json.arr(Json.fromInt(1), Json.fromString("a"), Json.arr(Json.fromInt(2)))
    )
    val m = new java.util.LinkedHashMap[String, Any]()
    m.put("z", 1)
    m.put("a", new BsonDocument("k", new BsonInt32(2)))
    m.put("m", java.util.Arrays.asList(new BsonDocument("q", BsonBoolean.TRUE)))
    val json = encodeAnyToJson(Map[String, Any]("m" -> m))
    assertEquals(json.hcursor.downField("m").keys.map(_.toList), Some(List("z", "a", "m")))
    assertEquals(json.hcursor.downField("m").downField("m").focus, Some(Json.arr(Json.obj("q" -> Json.True))))
    assertEquals(encodeAnyToJson(Array(1, 2)), Json.arr(Json.fromInt(1), Json.fromInt(2)))
  }

  test("a java.util.Map keeps its iteration order with more than four keys") {
    val m = new java.util.LinkedHashMap[String, Any]()
    List("k6", "k5", "k4", "k3", "k2", "k1").foreach(
      k => m.put(k, 1)
    )
    assertEquals(encodeAnyToJson(m).asObject.map(_.keys.toList), Some(List("k6", "k5", "k4", "k3", "k2", "k1")))
  }

  test("mixed nesting: BsonDocument in a java.util.List in an org.bson.Document in a Scala Map") {
    val inner = new org.bson.Document("l", java.util.Arrays.asList(new BsonDocument("b", new BsonInt32(1))))
    val json  = encodeAnyToJson(Map[String, Any]("outer" -> inner))
    assertEquals(json, Json.obj("outer" -> Json.obj("l" -> Json.arr(Json.obj("b" -> Json.fromInt(1))))))
  }

  test("an Array[Byte] is a JSON number array") {
    assertEquals(encodeAnyToJson(Array[Byte](1, -2)), Json.arr(Json.fromInt(1), Json.fromInt(-2)))
  }

  test("BsonTimestamp and BsonRegularExpression keep toString (a conversion would lose the increment or the options)") {
    val ts = new BsonTimestamp(1000, 1)
    assertEquals(encodeAnyToJson(ts), Json.fromString(ts.toString))
    val rx = new BsonRegularExpression("a.*", "i")
    assertEquals(encodeAnyToJson(rx), Json.fromString(rx.toString))
    assertEquals(encodeAnyToJson(Map[String, Any]("r" -> rx)), Json.obj("r" -> Json.fromString(rx.toString)))
  }

  test("characterization: MinKey, MaxKey, Undefined, DBPointer and JavaScriptWithScope keep toString without recursion") {
    val values = List[org.bson.BsonValue](
      new BsonMinKey(),
      new BsonMaxKey(),
      new BsonUndefined(),
      new BsonDbPointer("ns", new ObjectId("507f1f77bcf86cd799439011")),
      new BsonJavaScriptWithScope("x = 1", new BsonDocument("a", new BsonInt32(1)))
    )
    values.foreach(
      v => {
        assertEquals(encodeAnyToJson(v), Json.fromString(v.toString))
        assertEquals(encodeAnyToJson(Map[String, Any]("v" -> v)), Json.obj("v" -> Json.fromString(v.toString)))
      }
    )
  }

  test("a BsonBinary with a UUID subtype is the UUID string, a UUID subtype of the wrong length keeps toString") {
    val uuid = UUID.randomUUID()
    assertEquals(encodeAnyToJson(new BsonBinary(uuid, UuidRepresentation.STANDARD)), Json.fromString(uuid.toString))
    val broken = new BsonBinary(3.toByte, Array[Byte](1, 2, 3))
    assertEquals(encodeAnyToJson(broken), Json.fromString(broken.toString))
  }

  test("BsonDecimal128 and Decimal128 of NaN and the infinities are strings like in BsonJson") {
    List("NaN", "Infinity", "-Infinity").foreach(
      text => {
        val d = Decimal128.parse(text)
        assertEquals(encodeAnyToJson(d), Json.fromString(text))
        assertEquals(encodeAnyToJson(new BsonDecimal128(d)), Json.fromString(text))
        assertEquals(encodeAnyToJson(Map[String, Any]("d" -> d)), Json.obj("d" -> Json.fromString(text)))
        assertEquals(BsonJson.toJson(new BsonDecimal128(d)), Json.fromString(text))
      }
    )
    assertEquals(encodeAnyToJson(new BsonDecimal128(Decimal128.parse("2.50"))), Json.fromBigDecimal(BigDecimal("2.50")))
  }

  test("arrays of other element types") {
    assertEquals(encodeAnyToJson(Array("a", "b")), Json.arr(Json.fromString("a"), Json.fromString("b")))
    assertEquals(encodeAnyToJson(Array[Any](1, "x", null)), Json.arr(Json.fromInt(1), Json.fromString("x"), Json.Null))
    // a boxed byte array is an object array, only a primitive Array[Byte] keeps the toString fallback
    assertEquals(
      encodeAnyToJson(Array[java.lang.Byte](java.lang.Byte.valueOf(1.toByte), java.lang.Byte.valueOf(2.toByte))),
      Json.arr(Json.fromInt(1), Json.fromInt(2))
    )
  }

  test("a mutable Document as a Map value is a JSON object") {
    val d = org.mongodb.scala.bson.collection.mutable.Document("a" -> 1)
    assertEquals(encodeAnyToJson(Map[String, Any]("d" -> d)), Json.obj("d" -> Json.obj("a" -> Json.fromInt(1))))
  }

  test("characterization: 3.3.7 encoded a mutable Document as a Product with the field underlying (a toString text)") {
    val d = org.mongodb.scala.bson.collection.mutable.Document("a" -> 1)
    assertEquals(BsonJsonFixtures.refEncodeAnyToJson(d), Json.obj("underlying" -> Json.fromString(d.toBsonDocument.toString)))
  }

  test("a java.util.Map, a java.util.List and an array that contain themselves are rejected") {
    val m = new java.util.HashMap[String, Any]()
    m.put("self", m)
    intercept[IllegalArgumentException](encodeAnyToJson(m))
    intercept[IllegalArgumentException](encodeAnyToJson(Map[String, Any]("m" -> m)))
    val l = new java.util.ArrayList[Any]()
    l.add(l)
    intercept[IllegalArgumentException](encodeAnyToJson(l))
    val arr = new Array[Any](1)
    arr(0) = arr
    intercept[IllegalArgumentException](encodeAnyToJson(arr))
  }

  test("a cycle through a Scala collection is rejected") {
    val l = new java.util.ArrayList[Any]()
    val s = List[Any](l)
    l.add(s)
    intercept[IllegalArgumentException](encodeAnyToJson(s))
    val m = new java.util.HashMap[String, Any]()
    m.put("k", Map[String, Any]("back" -> m))
    intercept[IllegalArgumentException](encodeAnyToJson(m))
  }

  test("the same java.util.List twice (a diamond, no cycle) gives two equal arrays") {
    val shared = java.util.Arrays.asList[Any](1, 2)
    val m      = new java.util.LinkedHashMap[String, Any]()
    m.put("x", shared)
    m.put("y", shared)
    val array = Json.arr(Json.fromInt(1), Json.fromInt(2))
    assertEquals(encodeAnyToJson(m), Json.obj("x" -> array, "y" -> array))
  }

  test("java.util.Map keys that are equal after String.valueOf are merged, the last one wins") {
    val m = new java.util.LinkedHashMap[Any, Any]()
    m.put(1, "int")
    m.put("1", "string")
    assertEquals(encodeAnyToJson(m), Json.obj("1" -> Json.fromString("string")))
  }

  test("an override of encodeAnyToJson is used for nested values in a List, a Map and a case class") {
    val converter = new CirceConverter {
      override def encodeAnyToJson(a: Any, depth: Int = 0): Json = a match {
        case m: EncodeMoney => Json.fromString(s"${m.amount} EUR")
        case other          => super.encodeAnyToJson(other, depth)
      }
    }
    val euro = Json.fromString("5 EUR")
    assertEquals(converter.encodeAnyToJson(List(EncodeMoney(5))), Json.arr(euro))
    assertEquals(converter.encodeAnyToJson(Map[String, Any]("m" -> EncodeMoney(5))), Json.obj("m" -> euro))
    assertEquals(converter.encodeAnyToJson(EncodeWallet(EncodeMoney(5))), Json.obj("money" -> euro))
    assertEquals(converter.encodeAnyToJson(Some(Set(EncodeMoney(5)))), Json.arr(euro))
  }

  test("an override of encodeMapStringAny is used for a Map nested in a List") {
    val converter = new CirceConverter {
      override def encodeMapStringAny(a: Map[String, Any]): Json = Json.fromString("map")
    }
    assertEquals(converter.encodeAnyToJson(List(Map[String, Any]("a" -> 1))), Json.arr(Json.fromString("map")))
  }

  test("a cycle through a case class or an Option inside a java.util.List is rejected") {
    val l = new java.util.ArrayList[Any]()
    l.add(EncodeHolder(l))
    intercept[IllegalArgumentException](encodeAnyToJson(l))
    val o = new java.util.ArrayList[Any]()
    o.add(Some(o))
    intercept[IllegalArgumentException](encodeAnyToJson(o))
  }

  test("characterization: BsonJson throws for a UUID binary of the wrong length inside a BsonArray") {
    val array = new BsonArray(java.util.Arrays.asList(new BsonBinary(3.toByte, Array[Byte](1, 2, 3))))
    intercept[org.bson.BSONException](BsonJson.toJson(array))
  }

  test("encodeAnyToJson keeps null values") {
    assertEquals(encodeAnyToJson(null), Json.Null)
    assertEquals(encodeAnyToJson(Map("value" -> null)), Json.obj("value" -> Json.Null))
  }

  test("CirceSchema converts Enumeration values to strings") {
    @annotation.nowarn("cat=deprecation")
    val schema = new CirceSchema {}
    assertEquals(schema.encodeAnyToJson(Status.ACTIVE), Json.fromString("ACTIVE"))
  }

  test("decodeFromJson returns Enumeration values as string") {
    assertEquals(decodeFromJson(encodeAnyToJson(Status.ACTIVE)), "ACTIVE")
  }

  private val rawNegativeZeros: List[(String, Decimal128, Int)] =
    List(("-0", Decimal128.NEGATIVE_ZERO, 0), ("-0.000", Decimal128.parse("-0.000"), 3), ("-0E+3", Decimal128.parse("-0E+3"), -3))

  private def zeroOf(json: Json): BigDecimal = json.asNumber.flatMap(_.toBigDecimal).getOrElse(fail(s"not a number: ${json.noSpaces}"))

  private def assertZero(json: Json, scale: Int): Unit = {
    val zero = zeroOf(json)
    assertEquals(zero.signum, 0)
    assertEquals(zero.scale, scale)
    assertEquals(json, Json.fromBigDecimal(BigDecimal(0).setScale(scale)))
  }

  rawNegativeZeros.foreach {
    case (name, raw, scale) =>
      val wrapped = new BsonDecimal128(raw)
      test(s"a raw Decimal128 and a BsonDecimal128 negative zero $name is a JSON zero of scale $scale (top level, Map value, java.util.List, BsonArray)") {
        List[Any](raw, wrapped).foreach {
          value =>
            assertZero(encodeAnyToJson(value), scale)
            assertZero(encodeAnyToJson(Map[String, Any]("v" -> value)).hcursor.downField("v").focus.get, scale)
            assertEquals(
              zeroOf(io.circe.jawn.parse(new JsonConverter().toJson(Map[String, Any]("v" -> value))).toOption.get.hcursor.downField("v").focus.get).signum,
              0
            )
            assertZero(encodeAnyToJson(java.util.Arrays.asList[Any](1, value)).asArray.get(1), scale)
        }
        assertZero(encodeAnyToJson(new BsonArray(java.util.Arrays.asList(new BsonInt32(1), wrapped))).asArray.get(1), scale)
      }
  }
}

private case class EncodeMoney(amount: Int)

private case class EncodeWallet(money: EncodeMoney)

private case class EncodeHolder(list: java.util.List[Any])
