package dev.mongocamp.driver.mongodb.json
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.json.model.FooBar
import dev.mongocamp.driver.mongodb.json.model.HelloWorld
import dev.mongocamp.driver.mongodb.json.model.HelloWorld2
import dev.mongocamp.driver.mongodb.json.model.HelloWorld3
import dev.mongocamp.driver.mongodb.json.model.HelloWorld4
import io.circe.Decoder
import io.circe.DecodingFailure
import io.circe.ParsingFailure
import org.bson.types.ObjectId
import org.typelevel.jawn.IncompleteParseException
import scala.annotation.nowarn

case class BinaryHolder(name: String, data: Array[Byte])

class JsonConversionSuite extends munit.FunSuite {
  protected lazy val jsonConverter     = new JsonConverter()
  protected lazy val dropNullConverter = new JsonConverter(dropNullValues = true)

  test("Convert to List to Json") {
    assertEquals(jsonConverter.toJson(Array(1, 2)), "[1,2]")
    assertEquals(jsonConverter.toJson(List[Int]()), "[]")
    assertEquals(jsonConverter.toJson(List("hallo", "Welt")), "[\"hallo\",\"Welt\"]")
    assertEquals(jsonConverter.toJson(List(1, 2)), "[1,2]")
    assertEquals(jsonConverter.toJson(Array.empty[String]), "[]")
    assertEquals(jsonConverter.toJson(Array("hallo", "Welt")), "[\"hallo\",\"Welt\"]")
  }

  test("Array[Byte] survives the BSON and JSON round trip") {
    import dev.mongocamp.driver.mongodb._
    import io.circe.generic.auto._
    val doc     = Converter.toDocument(BinaryHolder("a", Array[Byte](1, 2, -3)))
    val json    = CirceConverter.encodeAnyToJson(BsonConverter.asMap(doc))
    val decoded = json.as[BinaryHolder].toOption.get
    assertEquals(decoded.name, "a")
    assertEquals(decoded.data.toList, List[Byte](1, 2, -3))
  }

  test("Convert Case Class with Any to Json") {
    // #region known-issue-any-format
    val isScala3         = scala.util.Properties.versionNumberString.startsWith("3.")
    val jString3: String = if (isScala3) {
      jsonConverter.toJson(HelloWorld3("servus", "welt"))
    }
    else {
      jsonConverter.toJson(HelloWorld3("servus", "welt").asInstanceOf[Any])
    }
    assertEquals(jString3, "{\"greetings\":\"servus\",\"name\":\"welt\"}")
    // #endregion known-issue-any-format
  }

  test("Convert Json to Case Class with Option using anyFormat") {
    assertEquals(jsonConverter.toJson(FooBar()), "{\"foo\":null,\"bar\":null}")
    assertEquals(dropNullConverter.toJson(FooBar()), "{}")
  }

  test("Convert Case Class to Json") {
    assertEquals(jsonConverter.toJson(HelloWorld("hello", "world")), "{\"greetings\":\"hello\",\"name\":\"world\"}")
    assertEquals(jsonConverter.toJson(HelloWorld("servus", "welt")), "{\"greetings\":\"servus\",\"name\":\"welt\"}")
    val jString: String = jsonConverter.toJson(HelloWorld2("servus", "welt", Option(HelloWorld("hello", "world")), List(1, 2, 3, 4, 5)))
    assertEquals(jString, "{\"greetings\":\"servus\",\"name\":\"welt\",\"option\":{\"greetings\":\"hello\",\"name\":\"world\"},\"subClass\":[1,2,3,4,5]}")
    val jString2: String = jsonConverter.toJson(HelloWorld2("servus", "welt", None, List.empty))
    assertEquals(jString2, "{\"greetings\":\"servus\",\"name\":\"welt\",\"option\":null,\"subClass\":[]}")
  }

  test("Convert to Json to List") {
    assertEquals(jsonConverter.toObjectOrThrow[List[String]]("[]"), List())
    assertEquals(jsonConverter.toObjectOrThrow[List[String]]("[\"hallo\",\"Welt\"]"), List("hallo", "Welt"))
    assertEquals(jsonConverter.toObjectOrThrow[List[Int]]("[1,2]"), List(1, 2))
    assertEquals(jsonConverter.toObjectOrThrow[Array[String]]("[\"hallo\",\"Welt\"]").last, Array("hallo", "Welt").last)
    assertEquals(jsonConverter.toObjectOrThrow[Array[Int]]("[1,2]").last, Array(1, 2).last)
  }

  test("Try to convert invalid strings") {
    assertEquals(jsonConverter.toObjectOption[List[String]](""), None)
    assertEquals(jsonConverter.toObjectOption[List[String]]("{}"), None)
    assertEquals(
      jsonConverter.toObjectRaw[List[String]](""),
      Left(value = ParsingFailure(message = "exhausted input", underlying = IncompleteParseException(msg = "exhausted input")))
    )
    assertEquals(
      jsonConverter.toObjectRaw[List[String]]("{}").swap.getOrElse(fail("expected a Left")).getMessage,
      "DecodingFailure at : Got value '{}' with wrong type, expecting array"
    )
  }

  test("toObjectOrThrow throws for invalid json") {
    intercept[ParsingFailure](jsonConverter.toObjectOrThrow[List[String]](""))
    intercept[DecodingFailure](jsonConverter.toObjectOrThrow[List[String]]("{}"))
  }

  @nowarn("cat=deprecation")
  private def deprecatedToObject(json: String): List[String] = jsonConverter.toObject[List[String]](json)

  @nowarn("cat=deprecation")
  private def deprecatedToObjectWithLogging(json: String): List[String] = jsonConverter.toObject[List[String]](json, shouldLogAsError = true)

  test("deprecated toObject returns null for invalid json") {
    assertEquals(deprecatedToObject(""), null)
    assertEquals(deprecatedToObject("{}"), null)
    assertEquals(deprecatedToObjectWithLogging(""), null)
  }

  test("Convert Json to Case Class") {
    assertEquals(jsonConverter.toObjectOrThrow[HelloWorld]("{\"name\":\"world\", \"greetings\":\"hello\"}"), HelloWorld("hello", "world"))
  }

  test("Convert Json with Strange String List") {
    assertEquals(
      jsonConverter.toObjectOrThrow[HelloWorld4]("{\"name\": [\"world\", null], \"greetings\":\"hello\"}"),
      HelloWorld4("hello", List(Option("world"), None))
    )
  }

  test("decode error message is logged readable") {
    val error   = jsonConverter.toObjectRaw[Map[String, Int]]("{").swap.toOption.get
    val message = jsonConverter.decodeErrorMessage(error)
    assert(!message.contains("LeftProjection"), message)
    assert(message.contains(error.getMessage), message)
  }

  test("invalid ObjectId field is None for toObjectOption and a DecodingFailure for toObjectRaw") {
    implicit val idDecoder: Decoder[ObjectId]           = jsonConverter.ObjectIdCodec
    implicit val holderDecoder: Decoder[ObjectIdHolder] =
      Decoder.instance(_.downField("id").as[ObjectId].map(ObjectIdHolder.apply))
    assertEquals(jsonConverter.toObjectOption[ObjectIdHolder]("{\"id\":\"xyz\"}"), None)
    assert(jsonConverter.toObjectRaw[ObjectIdHolder]("{\"id\":\"xyz\"}").left.exists(_.isInstanceOf[DecodingFailure]))
    assertEquals(
      jsonConverter.toObjectOption[ObjectIdHolder]("{\"id\":\"507f1f77bcf86cd799439011\"}"),
      Some(ObjectIdHolder(new ObjectId("507f1f77bcf86cd799439011")))
    )
  }
}

case class ObjectIdHolder(id: ObjectId)
