package dev.mongocamp.driver.mongodb.schema

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.mongodb.scala.documentToUntypedDocument
import org.bson.BsonArray
import org.mongodb.scala.Document

class SchemaSampleSuite extends munit.FunSuite {

  private val suffix = System.nanoTime().toString
  private def newDao(name: String): MongoDAO[Document] = new MongoDAO[Document](TestDatabase.provider, s"schema_sample_${name}_$suffix") {}
  private def fill(dao: MongoDAO[Document], n: Int): Unit = {
    dao.drop().result()
    if (n > 0) {
      dao.insertMany((1 to n).map(i => Document("i" -> i, "name" -> s"name$i"))).result()
    }
  }

  test("percentageOfAnalysed is the fraction of a sampled analysis (1000 documents, sample 100)") {
    val dao = newDao("p1000")
    try {
      fill(dao, 1000)
      val analysis = new SchemaExplorer().analyzeSchema(dao, sample = Some(100))
      assertEquals(analysis.count, 1000L)
      assertEquals(analysis.sample, 100L)
      assertEquals(analysis.percentageOfAnalysed, 0.1)
    }
    finally dao.drop().result()
  }

  test("characterization percentageOfAnalysed is 1.0 for a full analysis") {
    val dao = newDao("pfull")
    try {
      fill(dao, 1000)
      val analysis = new SchemaExplorer().analyzeSchema(dao)
      assertEquals(analysis.sample, 1000L)
      assertEquals(analysis.percentageOfAnalysed, 1.0)
    }
    finally dao.drop().result()
  }

  test("characterization percentageOfAnalysed is 0.0 for an empty collection") {
    val dao = newDao("pempty")
    try {
      fill(dao, 0)
      val analysis = new SchemaExplorer().analyzeSchema(dao)
      assertEquals(analysis.count, 0L)
      assertEquals(analysis.percentageOfAnalysed, 0.0)
    }
    finally dao.drop().result()
  }

  test("characterization percentageOfAnalysed is 1.0 when the sample is larger than the collection") {
    val dao = newDao("plarge")
    try {
      fill(dao, 1000)
      val analysis = new SchemaExplorer().analyzeSchema(dao, sample = Some(5000))
      assertEquals(analysis.sample, 1000L)
      assertEquals(analysis.percentageOfAnalysed, 1.0)
    }
    finally dao.drop().result()
  }

  test("analyzeFields samples without a count query, analyzeSchema runs none (estimated count)") {
    val dao = newDao("fields5000")
    try {
      fill(dao, 5000)
      val explorer = new SchemaExplorer()

      val beforeSchema = SchemaExplorer.countQueries.get()
      val analysis     = explorer.analyzeSchema(dao, sample = Some(100))
      assertEquals(SchemaExplorer.countQueries.get() - beforeSchema, 0L, "analyzeSchema uses the estimated document count, no count query")
      assertEquals(analysis.count, 5000L, "the estimated count of an untouched collection is 5000")

      val beforeFields = SchemaExplorer.countQueries.get()
      val (sampled, fields) = explorer.analyzeFields(dao, sample = Some(100))
      assertEquals(sampled, 100L)
      assertEquals(fields.map(_.name).toSet, Set("_id", "i", "name"))
      assertEquals(SchemaExplorer.countQueries.get() - beforeFields, 0L, "analyzeFields must not run a count query")
    }
    finally dao.drop().result()
  }

  test("characterization the field pipeline starts with a $sample stage when a sample is given") {
    val pipeline = new SchemaExplorer().fieldsPipeline(10, Some(100))
    val registry = org.mongodb.scala.MongoClient.DEFAULT_CODEC_REGISTRY
    val head     = pipeline.head.toBsonDocument(classOf[org.bson.BsonDocument], registry)
    assert(head.containsKey("$sample"))
    assertEquals(head.getDocument("$sample").getInt32("size").getValue, 100)
    assert(!new SchemaExplorer().fieldsPipeline(10, None).head.toBsonDocument(classOf[org.bson.BsonDocument], registry).containsKey("$sample"))
  }

  private def detect(dao: MongoDAO[Document], deepth: Int = 10): String = new SchemaExplorer().detectSchema(dao, deepth).toJson

  test("empty array field: detectSchema returns without exception and has no items") {
    val dao = newDao("emptyarray")
    try {
      dao.drop().result()
      dao.insertMany((1 to 3).map(i => Document("i" -> i, "tags" -> new BsonArray()))).result()
      val json = detect(dao)
      assert(json.contains("\"tags\""), json)
      assert(!json.contains("\"Error\""), json)
    }
    finally dao.drop().result()
  }

  test("depth 0 with array: detectSchema returns without exception") {
    val dao = newDao("depth0")
    try {
      dao.drop().result()
      dao.insertMany((1 to 3).map(i => Document("i" -> i, "tags" -> Seq("a", "b")))).result()
      val json = detect(dao, deepth = 0)
      assert(json.nonEmpty)
      assert(!json.contains("\"Error\""), json)
    }
    finally dao.drop().result()
  }

  test("array of objects in oneOf has $ref and no type Error anywhere") {
    val dao = newDao("oneofarray")
    try {
      dao.drop().result()
      dao.insertMany(Seq(Document("x" -> "text"), Document("x" -> Seq(Document("a" -> 1), Document("a" -> 2))))).result()
      val json = detect(dao)
      assert(json.contains("oneOf"), json)
      assert("\"items\":\\{\"\\$ref\":\"#/\\$defs/[^\"]+\"\\}".r.findFirstIn(json).isDefined, json)
      assert(!json.contains("\"Error\""), json)
    }
    finally dao.drop().result()
  }

  test("JSON uses $defs instead of definitions, the root $ref points to #/$defs/") {
    val dao = newDao("defs")
    try {
      dao.drop().result()
      dao.insertMany(Seq(Document("a" -> Document("b" -> 1)), Document("a" -> Document("b" -> 2)))).result()
      val json = detect(dao)
      assert(json.contains("\"$defs\":"), json)
      assert(!json.contains("definitions"), json)
      assert(json.contains("\"$ref\":\"#/$defs/"), json)
      assert(!json.contains("#/definitions/"), json)
    }
    finally dao.drop().result()
  }

  test("ObjectId pattern is exactly 24 hex characters") {
    val dao = newDao("objectid")
    try {
      fill(dao, 3)
      val json = detect(dao)
      assert(json.contains("^[a-fA-F0-9]{24}$"), json)
      assert(!json.contains("^([a-fA-F0-9]{2})+$"), json)
    }
    finally dao.drop().result()
  }
}
