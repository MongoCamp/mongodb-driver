package dev.mongocamp.driver.mongodb.schema

import com.mongodb.MongoException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.util.Date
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
import org.mongodb.scala.model.CreateCollectionOptions
import org.mongodb.scala.model.ValidationAction
import org.mongodb.scala.model.ValidationLevel
import org.mongodb.scala.model.ValidationOptions
import org.mongodb.scala.Document

class SchemaBsonTypesSuite extends munit.FunSuite {

  private val suffix                                   = System.nanoTime().toString
  private def newDao(name: String): MongoDAO[Document] = new MongoDAO[Document](TestDatabase.provider, s"schema_bson_${name}_$suffix") {}

  private val jsonSchemaTypes = Set("string", "number", "integer", "boolean", "object", "array", "null")

  private def withSchema(name: String, documents: BsonDocument*)(check: JsonSchema => Unit): Unit = {
    val dao = newDao(name)
    try {
      dao.drop().result()
      dao
        .insertMany(
          documents.map(
            d => Document(d)
          )
        )
        .result()
      check(new SchemaExplorer().detectSchema(dao))
    }
    finally dao.drop().result()
  }

  private def rootProperties(schema: JsonSchema): Map[String, Map[String, Any]] =
    schema.`$defs`(schema.`$ref`.stripPrefix("#/$defs/")).properties

  private def allTypeValues(value: Any): List[String] = value match {
    case d: JsonSchemaDefinition => allTypeValues(d.`type`) ++ d.properties.values.flatMap(allTypeValues)
    case m: Map[_, _]            =>
      m.toList.flatMap {
        case (k, v) => if (k == "type" && v.isInstanceOf[String]) List(v.asInstanceOf[String]) else allTypeValues(v)
      }
    case l: Iterable[_] => l.toList.flatMap(allTypeValues)
    case _              => Nil
  }

  private def allEmptyAnyOf(value: Any): Boolean = value match {
    case d: JsonSchemaDefinition => d.properties.values.exists(allEmptyAnyOf)
    case m: Map[_, _]            =>
      m.exists {
        case (k, v) => (k == "anyOf" && v == Nil) || allEmptyAnyOf(v)
      }
    case l: Iterable[_] => l.exists(allEmptyAnyOf)
    case _              => false
  }

  private def manyTypes: BsonDocument =
    new BsonDocument()
      .append("dec", new BsonDecimal128(Decimal128.parse("12.5")))
      .append("bin", new BsonBinary(Array[Byte](1, 2, 3)))
      .append("ts", new BsonTimestamp(1, 1))
      .append("rx", new BsonRegularExpression("a.*"))
      .append("minK", new BsonMinKey())
      .append("maxK", new BsonMaxKey())
      .append("js", new BsonJavaScript("1 + 1"))
      .append("oid", new BsonObjectId(new ObjectId()))
      .append("dt", new BsonDateTime(new Date().getTime))
      .append("lng", new BsonInt64(5L))
      .append("int", new BsonInt32(5))
      .append("dbl", new BsonDouble(1.5))
      .append("flag", new BsonBoolean(true))
      .append("nul", new BsonNull())
      .append("str", new BsonString("s"))
      .append("obj", new BsonDocument("inner", new BsonDecimal128(Decimal128.parse("1"))))
      .append("arr", new BsonArray(java.util.Arrays.asList(new BsonDecimal128(Decimal128.parse("1")), new BsonBinary(Array[Byte](1)))))

  test("decimal is a number and keeps the BSON type in x-bsonType") {
    withSchema("dec", manyTypes) {
      schema =>
        val dec = rootProperties(schema)("dec")
        assertEquals(dec("type"), "number")
        assertEquals(dec("x-bsonType"), "decimal")
    }
  }

  test("binData is a base64 string and keeps the BSON type in x-bsonType") {
    withSchema("bin", manyTypes) {
      schema =>
        val bin = rootProperties(schema)("bin")
        assertEquals(bin("type"), "string")
        assertEquals(bin("contentEncoding"), "base64")
        assertEquals(bin("x-bsonType"), "binData")
    }
  }

  test("no BSON type name is used as JSON schema type") {
    withSchema("alltypes", manyTypes) {
      schema =>
        val types = allTypeValues(schema.`$defs`.values.toList)
        assert(types.nonEmpty)
        val invalid = types.filterNot(jsonSchemaTypes.contains)
        assertEquals(invalid, Nil, s"BSON type names used as JSON schema type: $invalid")
    }
  }

  test("a field without a detectable type is the empty schema, never anyOf []") {
    // arrays that only ever contain empty arrays and empty objects have no detectable element type
    val doc = new BsonDocument()
      .append("emptyArr", new BsonArray())
      .append("nested", new BsonArray(java.util.Arrays.asList(new BsonArray(), new BsonArray())))
      .append("emptyObj", new BsonDocument())
    withSchema("empty", doc) {
      schema =>
        assert(!allEmptyAnyOf(schema.`$defs`.values.toList), schema.toJson)
    }
  }

  test("inlined has no $ref and no $defs and equals the referenced structure") {
    val doc = new BsonDocument()
      .append("obj", new BsonDocument("inner", new BsonDocument("leaf", new BsonInt32(1))))
      .append("list", new BsonArray(java.util.Arrays.asList(new BsonDocument("x", new BsonInt32(1)))))
    withSchema("inlined", doc) {
      schema =>
        val inlined = schema.inlined
        val json    = inlined.toString
        assert(!json.contains("$ref"), json)
        assert(!json.contains("$defs"), json)
        assertEquals(inlined("type"), "object")
        val props = inlined("properties").asInstanceOf[Map[String, Map[String, Any]]]
        val obj   = props("obj")
        assertEquals(obj("type"), "object")
        val inner = obj("properties").asInstanceOf[Map[String, Map[String, Any]]]("inner")
        assertEquals(inner("type"), "object")
        assertEquals(inner("properties").asInstanceOf[Map[String, Map[String, Any]]]("leaf")("type"), "integer")
        val items = props("list")("items").asInstanceOf[Map[String, Any]]
        assertEquals(items("type"), "object")
        assert(items("properties").asInstanceOf[Map[String, Any]].contains("x"))
    }
  }

  test("every BSON type, also those the server cannot store, maps to a JSON schema type and keeps its name in x-bsonType") {
    val explorer = new SchemaExplorer()
    val expected = Map(
      "double"              -> ("number", None),
      "string"              -> ("string", None),
      "object"              -> ("object", None),
      "array"               -> ("array", None),
      "binData"             -> ("string", Some("binData")),
      "undefined"           -> ("null", Some("undefined")),
      "objectId"            -> ("string", Some("objectId")),
      "bool"                -> ("boolean", None),
      "date"                -> ("string", Some("date")),
      "null"                -> ("null", None),
      "regex"               -> ("string", Some("regex")),
      "dbPointer"           -> ("string", Some("dbPointer")),
      "javascript"          -> ("string", Some("javascript")),
      "symbol"              -> ("string", Some("symbol")),
      "javascriptWithScope" -> ("string", Some("javascriptWithScope")),
      "int"                 -> ("integer", None),
      "timestamp"           -> ("object", Some("timestamp")),
      "long"                -> ("integer", None),
      "decimal"             -> ("number", Some("decimal")),
      "minKey"              -> ("object", Some("minKey")),
      "maxKey"              -> ("object", Some("maxKey"))
    )
    // every BSON alias is checked, a new alias cannot slip through
    assertEquals(expected.keySet, JsonSchema.BsonTypeAliases)
    expected
      .filterNot(
        e => Set("object", "array").contains(e._1)
      )
      .foreach {
        case (bson, (json, annotation)) =>
          val schema = explorer.scalarSchema(bson)
          assertEquals(schema("type"), json, bson)
          assertEquals(schema.get("x-bsonType"), annotation, bson)
          assert(jsonSchemaTypes.contains(json))
          annotation.foreach(
            a => assert(JsonSchema.BsonTypeAliases.contains(a), s"$a is not a bsonType alias")
          )
      }
    // an unknown type accepts any value and never uses its name as type
    val unknown = explorer.scalarSchema("somethingNew")
    assertEquals(unknown, Map[String, Any]("x-bsonType" -> "somethingNew"))
  }

  test("schemaOf is the empty schema for a field without a detected type") {
    val field = SchemaAnalysisField("f", "f", List(), 1, 1.0, scala.collection.mutable.ArrayBuffer())
    assertEquals(new SchemaExplorer().schemaOf(field, "F", scala.collection.mutable.Map[String, JsonSchemaDefinition]()), Map[String, Any]())
  }

  test("toValidatorSchema uses only keywords of a MongoDB $jsonSchema validator") {
    withSchema("validator", manyTypes) {
      schema =>
        val validator = schema.toValidatorSchema
        val json      = validator.toString
        List("$ref", "$defs", "$schema", "x-bsonType", "contentEncoding", "format", "integer").foreach(
          k => assert(!json.contains(k), s"$k in $json")
        )
        val props = validator("properties").asInstanceOf[Map[String, Map[String, Any]]]
        assertEquals(props("dec")("bsonType"), "decimal")
        assertEquals(props("bin")("bsonType"), "binData")
        assertEquals(props("oid")("bsonType"), "objectId")
        assertEquals(props("lng")("bsonType"), List("int", "long"))
    }
  }

  private def errorCodes(t: Throwable): List[Int] = {
    val own = t match {
      case e: MongoException => List(e.getCode)
      case _                 => Nil
    }
    own ++ Option(t.getCause).filterNot(_ eq t).toList.flatMap(errorCodes)
  }

  test("a validator built from toValidatorSchema accepts the sampled documents and rejects an invalid one (code 121)") {
    val source      = newDao("live_source")
    val target      = newDao("live_target")
    def bin(b: Int) = new BsonBinary(Array[Byte](b.toByte))
    val first       = new BsonDocument()
      .append("name", new BsonString("a"))
      .append("oid", new BsonObjectId(new ObjectId()))
      .append("created", new BsonDateTime(new Date().getTime))
      .append("dec", new BsonDecimal128(Decimal128.parse("12.5")))
      .append("bin", bin(1))
      .append("big", new BsonInt64(5000000000L))
      .append("small", new BsonInt32(5))
      .append("ratio", new BsonDouble(1.5))
      .append("flag", new BsonBoolean(true))
      .append("nothing", new BsonNull())
      .append("empty", new BsonDocument())
      .append("nested", new BsonDocument("a", new BsonInt32(1)).append("b", new BsonDocument("c", new BsonString("x"))))
      .append(
        "items",
        new BsonArray(
          java.util.Arrays.asList(new BsonDocument("k", new BsonInt32(1)), new BsonDocument("k", new BsonInt32(2)).append("extra", new BsonString("y")))
        )
      )
      .append("sb", bin(2))
      .append("ns", new BsonNull())
      .append("mixed", new BsonArray(java.util.Arrays.asList(new BsonString("s"), new BsonDocument("k", new BsonInt32(1)))))
      .append("ts", new BsonTimestamp(1, 1))
      .append("rx", new BsonRegularExpression("a.*", "i"))
      .append("js", new BsonJavaScript("1 + 1"))
      .append("jsws", new BsonJavaScriptWithScope("x", new BsonDocument("x", new BsonInt32(1))))
      .append("minK", new BsonMinKey())
      .append("maxK", new BsonMaxKey())
      .append("sym", new BsonSymbol("sym"))
      .append("dbp", new BsonDbPointer("db.coll", new ObjectId()))
    // BsonUndefined is not inserted: undefined is deprecated in BSON and it is unverified that the server accepts it (insert and bsonType validator)
    val second = new BsonDocument()
      .append("name", new BsonString("b"))
      .append("big", new BsonInt32(3))
      .append("sb", new BsonString("text"))
      .append("ns", new BsonString("text"))
      .append("mixed", new BsonArray(java.util.Arrays.asList(new BsonString("t"))))
      .append("ratio", new BsonInt32(3))
      .append("nested", new BsonDocument("a", new BsonInt32(2)))
      .append("items", new BsonArray(java.util.Arrays.asList(new BsonDocument("k", new BsonInt32(3)))))
    try {
      source.drop().result()
      target.drop().result()
      source.insertMany(Seq(Document(first), Document(second))).result()
      // #region schema-validator
      val schema    = new SchemaExplorer().detectSchema(source)
      val validator = documentFromScalaMap(Map[String, Any]("$jsonSchema" -> schema.toValidatorSchema))
      val options   = CreateCollectionOptions().validationOptions(
        ValidationOptions().validator(validator).validationLevel(ValidationLevel.STRICT).validationAction(ValidationAction.ERROR)
      )
      TestDatabase.provider.database().createCollection(target.name, options).result()
      // #endregion schema-validator
      source
        .find()
        .resultList()
        .foreach(
          d => target.insertOne(d).result()
        )
      assertEquals(target.count().result(), 2L)
      // every field keeps its type in the validator, a field degraded to {} would accept any value
      val validatorProps                     = schema.toValidatorSchema("properties").asInstanceOf[Map[String, Map[String, Any]]]
      def typeOf(field: String): Option[Any] = validatorProps(field).get("bsonType").orElse(validatorProps(field).get("type"))
      val expectedTypes                      = Map[String, Any](
        "name"    -> "string",
        "oid"     -> "objectId",
        "created" -> "date",
        "dec"     -> "decimal",
        "bin"     -> "binData",
        "small"   -> List("int", "long"),
        "flag"    -> "boolean",
        "nothing" -> "null",
        "empty"   -> "object",
        "nested"  -> "object",
        "items"   -> "array",
        "mixed"   -> "array",
        "ts"      -> "timestamp",
        "rx"      -> "regex",
        "js"      -> "javascript",
        "jsws"    -> "javascriptWithScope",
        "minK"    -> "minKey",
        "maxK"    -> "maxKey",
        "sym"     -> "symbol",
        "dbp"     -> "dbPointer"
      )
      expectedTypes.foreach {
        case (field, expectedType) => assertEquals(typeOf(field), Some(expectedType), field)
      }
      // fields of several types: an anyOf over the branches (or a merged type), never the empty schema
      def branchTypes(field: String): Set[Any] =
        validatorProps(field)
          .get("anyOf")
          .map(
            _.asInstanceOf[List[Map[String, Any]]]
              .flatMap(
                b => b.get("bsonType").orElse(b.get("type"))
              )
              .toSet
          )
          .getOrElse(typeOf(field).toSet)
      assertEquals(branchTypes("big"), Set[Any](List("int", "long")), validatorProps("big").toString)
      assertEquals(branchTypes("ratio"), Set[Any]("number"), validatorProps("ratio").toString)
      assertEquals(branchTypes("sb"), Set[Any]("binData", "string"), validatorProps("sb").toString)
      assertEquals(branchTypes("ns"), Set[Any]("null", "string"), validatorProps("ns").toString)
      val props = schema.`$defs`(schema.`$ref`.stripPrefix("#/$defs/")).properties
      assert(props("sb").contains("anyOf") && props("ns").contains("anyOf"), props.toString)
      assert(props("mixed")("items").asInstanceOf[Map[String, Any]].contains("anyOf"), props.toString)
      val invalid = Document(first.clone().append("_id", new BsonObjectId(new ObjectId())).append("dec", new BsonString("not a decimal")))
      val failure = intercept[Throwable](target.insertOne(invalid).result())
      assert(errorCodes(failure).contains(121), failure.toString)
    }
    finally {
      source.drop().result()
      target.drop().result()
    }
  }

  test("a field with several BSON types sharing one JSON type is an anyOf with every branch") {
    val first  = new BsonDocument().append("f", new BsonBinary(Array[Byte](1))).append("g", new BsonNull())
    val second = new BsonDocument().append("f", new BsonString("s")).append("g", new BsonString("s"))
    withSchema("anyof", first, second) {
      schema =>
        val props = rootProperties(schema)
        assert(!props("f").contains("oneOf") && !props("g").contains("oneOf"), props.toString)
        val f = props("f")("anyOf").asInstanceOf[List[Map[String, Any]]]
        assertEquals(f.size, 2)
        assert(f.contains(Map[String, Any]("type" -> "string")), f.toString)
        assert(f.exists(_.get("x-bsonType").contains("binData")), f.toString)
        val g = props("g")("anyOf").asInstanceOf[List[Map[String, Any]]]
        assertEquals(g.toSet, Set[Map[String, Any]](Map("type" -> "string"), Map("type" -> "null")))
    }
  }

  test("an array of strings and objects has an items anyOf with a string and an object branch") {
    val doc = new BsonDocument().append("arr", new BsonArray(java.util.Arrays.asList(new BsonString("s"), new BsonDocument("k", new BsonInt32(1)))))
    withSchema("itemsanyof", doc) {
      schema =>
        val arr      = schema.inlined("properties").asInstanceOf[Map[String, Map[String, Any]]]("arr")
        val items    = arr("items").asInstanceOf[Map[String, Any]]
        val branches = items("anyOf").asInstanceOf[List[Map[String, Any]]]
        assertEquals(branches.size, 2, branches.toString)
        assert(branches.exists(_.get("type").contains("string")), branches.toString)
        assert(
          branches.exists(
            b => b.get("type").contains("object") && b("properties").asInstanceOf[Map[String, Any]].contains("k")
          ),
          branches.toString
        )
    }
  }

  test("toValidatorSchema emits no bsonType for an unknown x-bsonType") {
    val definition =
      JsonSchemaDefinition("object", "Root", additionalProperties = false, Nil, Map("f" -> Map[String, Any]("type" -> "string", "x-bsonType" -> "missing")))
    val validator = JsonSchema("Root", Map("Root" -> definition)).toValidatorSchema
    val f         = validator("properties").asInstanceOf[Map[String, Map[String, Any]]]("f")
    assertEquals(f, Map[String, Any]())
    assert(!validator.contains("required"))
  }

  test("the BSON type names are matched without the default locale (Turkish)") {
    val previous = java.util.Locale.getDefault
    try {
      java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr"))
      withSchema("turkish", new BsonDocument("_id", new BsonObjectId(new ObjectId())).append("oid", new BsonObjectId(new ObjectId()))) {
        schema =>
          val props = rootProperties(schema)
          assertEquals(props("oid")("x-bsonType"), "objectId")
          assertEquals(props("oid")("type"), "string")
      }
    }
    finally java.util.Locale.setDefault(previous)
  }
}
