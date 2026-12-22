package dev.mongocamp.driver.mongodb.schema

import com.mongodb.event.CommandFailedEvent
import com.mongodb.event.CommandListener
import com.mongodb.event.CommandStartedEvent
import com.mongodb.event.CommandSucceededEvent
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.util.concurrent.ConcurrentLinkedQueue
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonDouble
import org.bson.BsonInt32
import org.bson.BsonString
import org.bson.BsonValue
import org.mongodb.scala.Document
import scala.jdk.CollectionConverters._

class SchemaSampleSuite extends munit.FunSuite {

  private val suffix                                      = System.nanoTime().toString
  private def newDao(name: String): MongoDAO[Document]    = new MongoDAO[Document](TestDatabase.provider, s"schema_sample_${name}_$suffix") {}
  private def fill(dao: MongoDAO[Document], n: Int): Unit = {
    dao.drop().result()
    if (n > 0) {
      dao
        .insertMany(
          (1 to n).map(
            i => Document("i" -> i, "name" -> s"name$i")
          )
        )
        .result()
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

  test("analyzeSchema sends one aggregate and no count aggregation, analyzeFields sends no count at all") {
    val commands = new ConcurrentLinkedQueue[(String, BsonDocument)]()
    val listener = new CommandListener {
      override def commandStarted(event: CommandStartedEvent): Unit     = commands.add(event.getCommandName -> event.getCommand.clone())
      override def commandSucceeded(event: CommandSucceededEvent): Unit = {}
      override def commandFailed(event: CommandFailedEvent): Unit       = {}
    }
    val listenedProvider = DatabaseProvider(TestDatabase.provider.config.copy(commandListener = List(listener)))
    val name             = s"schema_sample_listened_$suffix"
    val dao              = new MongoDAO[Document](listenedProvider, name) {}
    try {
      fill(dao, 5000)
      val explorer = new SchemaExplorer()

      def aggregates(): List[BsonDocument] = commands.asScala.filter(_._1 == "aggregate").map(_._2).toList
      // the only aggregate is the field analysis, a countDocuments aggregate ($match/$group or $count) would be a second one
      def isFieldsPipeline(command: BsonDocument): Boolean = command.getArray("pipeline").get(0).asDocument().containsKey("$sample")

      commands.clear()
      val analysis = explorer.analyzeSchema(dao, sample = Some(100))
      assertEquals(analysis.sample, 100L)
      assertEquals(analysis.count, 5000L)
      assertEquals(aggregates().size, 1, commands.asScala.map(_._1).toString)
      assert(aggregates().forall(isFieldsPipeline), aggregates().toString)
      // a filterless estimatedDocumentCount may be a count command, a count with a filter would not be an estimate
      commands.asScala
        .filter(_._1 == "count")
        .foreach(
          c => assert(!c._2.containsKey("query") || c._2.getDocument("query").isEmpty, c._2.toString)
        )

      commands.clear()
      explorer.analyzeFields(dao, sample = Some(100))
      assertEquals(aggregates().size, 1)
      assert(!commands.asScala.exists(_._1 == "count"), commands.asScala.map(_._1).toString)
      assert(aggregates().forall(isFieldsPipeline), aggregates().toString)
    }
    finally {
      dao.drop().result()
      listenedProvider.closeClient()
    }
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

  private def arr(values: BsonValue*): BsonArray                                  = new BsonArray(values.asJava)
  private def detectSchema(dao: MongoDAO[Document], deepth: Int = 10): JsonSchema = new SchemaExplorer().detectSchema(dao, deepth)
  private def rootProperties(schema: JsonSchema): Map[String, Map[String, Any]]   = schema.`$defs`(schema.`$ref`.stripPrefix("#/$defs/")).properties
  private def withDocuments(name: String, documents: Seq[Document])(body: MongoDAO[Document] => Unit): Unit = {
    val dao = newDao(name)
    try {
      dao.drop().result()
      dao.insertMany(documents).result()
      body(dao)
    }
    finally dao.drop().result()
  }
  private def refNames(json: String): List[String] = "\"\\$ref\":\"#/\\$defs/([^\"]+)\"".r.findAllMatchIn(json).map(_.group(1)).toList

  test("empty array field: detectSchema returns without exception and the array has no items") {
    withDocuments(
      "emptyarray",
      (1 to 3).map(
        i => Document("i" -> i, "tags" -> new BsonArray())
      )
    ) {
      dao =>
        val tags = rootProperties(detectSchema(dao))("tags")
        assertEquals(tags, Map[String, Any]("type" -> "array"))
    }
  }

  test("depth 0 with array: detectSchema returns without exception and describes the array without items") {
    withDocuments(
      "depth0",
      (1 to 3).map(
        i => Document("i" -> i, "tags" -> Seq("a", "b"))
      )
    ) {
      dao =>
        val schema = detectSchema(dao, deepth = 0)
        assert(schema.`$ref`.startsWith("#/$defs/"))
        val properties = rootProperties(schema)
        assertEquals(properties("i"), Map[String, Any]("type" -> "integer"))
        assertEquals(properties("tags"), Map[String, Any]("type" -> "array"))
        assert(!schema.toJson.contains("\"Error\""))
    }
  }

  test("integer and floating point element types collapse to number") {
    withDocuments("mixednumbers", Seq(Document("x" -> arr(new BsonInt32(1), new BsonDouble(2.5))))) {
      dao =>
        val x = rootProperties(detectSchema(dao))("x")
        assertEquals(x, Map[String, Any]("type" -> "array", "items" -> Map[String, Any]("type" -> "number")))
    }
  }

  test("integer and floating point field types collapse to number") {
    withDocuments("mixedfield", Seq(Document("n" -> 1), Document("n" -> 2.5))) {
      dao =>
        assertEquals(rootProperties(detectSchema(dao))("n"), Map[String, Any]("type" -> "number"))
    }
  }

  test("a definition named like its parent field does not overwrite the object definition") {
    withDocuments(
      "collision",
      Seq(Document("node" -> Document("a" -> 1)), Document("node" -> arr(new BsonDocument("node", new BsonDocument("b", new BsonInt32(1))))))
    ) {
      dao =>
        val schema    = detectSchema(dao)
        val anyOf     = rootProperties(schema)("node")("anyOf").asInstanceOf[List[Map[String, Any]]]
        val objectRef = anyOf.flatMap(_.get("$ref")).head.toString.stripPrefix("#/$defs/")
        val itemsRef  = anyOf.flatMap(_.get("items")).head.asInstanceOf[Map[String, Any]]("$ref").toString.stripPrefix("#/$defs/")
        assert(objectRef != itemsRef)
        assertEquals(schema.`$defs`(objectRef).properties.keySet, Set("a"))
        val itemProperties = schema.`$defs`(itemsRef).properties
        assertEquals(itemProperties.keySet, Set("node"))
        val innerRef = itemProperties("node")("$ref").toString.stripPrefix("#/$defs/")
        assert(innerRef != objectRef && innerRef != itemsRef)
        assertEquals(schema.`$defs`(innerRef).properties.keySet, Set("b"))
        refNames(schema.toJson).foreach(
          name => assert(schema.`$defs`.contains(name), name)
        )
    }
  }

  test("mixed string and object element types give items anyOf with a $ref that resolves") {
    withDocuments("mixedobject", Seq(Document("x" -> arr(new BsonDocument("k", new BsonInt32(1)), new BsonString("a"))))) {
      dao =>
        val schema = detectSchema(dao)
        val anyOf  = rootProperties(schema)("x")("items").asInstanceOf[Map[String, Any]]("anyOf").asInstanceOf[List[Map[String, Any]]]
        assertEquals(anyOf.size, 2)
        assert(anyOf.exists(_.get("type").contains("string")), anyOf.toString)
        assert(anyOf.exists(_.contains("$ref")), anyOf.toString)
        refNames(schema.toJson).foreach(
          name => assert(schema.`$defs`.contains(name), name)
        )
    }
  }

  test("nested array of arrays describes the inner elements") {
    withDocuments("nestedarray", Seq(Document("x" -> arr(arr(new BsonInt32(1), new BsonInt32(2)), arr(new BsonInt32(3)))))) {
      dao =>
        val items = rootProperties(detectSchema(dao))("x")("items").asInstanceOf[Map[String, Any]]
        assertEquals(items("type"), "array")
        assertEquals(items("items"), Map[String, Any]("type" -> "integer"))
    }
  }

  test("a field that is an object and an array of objects gets a separate definition for the elements") {
    withDocuments("objectandarray", Seq(Document("x" -> Document("a" -> 1)), Document("x" -> Seq(Document("b" -> "s"))))) {
      dao =>
        val schema = detectSchema(dao)
        val anyOf  = rootProperties(schema)("x")("anyOf").asInstanceOf[List[Map[String, Any]]]
        assertEquals(anyOf.size, 2)
        val objectRef = anyOf.flatMap(_.get("$ref")).head.toString.stripPrefix("#/$defs/")
        val itemsRef  = anyOf.flatMap(_.get("items")).head.asInstanceOf[Map[String, Any]]("$ref").toString.stripPrefix("#/$defs/")
        assert(objectRef != itemsRef)
        assertEquals(schema.`$defs`(objectRef).properties.keySet, Set("a"))
        assertEquals(schema.`$defs`(itemsRef).properties.keySet, Set("b"))
    }
  }

  test("every $defs reference in the JSON resolves to a definition") {
    withDocuments("refs", Seq(Document("a" -> Document("b" -> Seq(Document("c" -> 1)))), Document("a" -> Document("b" -> Seq(Document("c" -> 2)))))) {
      dao =>
        val schema = detectSchema(dao)
        val names  = refNames(schema.toJson)
        assert(names.size >= 3, names.toString)
        names.foreach(
          name => assert(schema.`$defs`.contains(name), name)
        )
    }
  }

  test("percentageOfAnalysed is between 0 and 1 and above 0 for a sampled analysis") {
    withDocuments(
      "percentage",
      (1 to 10).map(
        i => Document("i" -> i)
      )
    ) {
      dao =>
        val analysis = new SchemaExplorer().analyzeSchema(dao, sample = Some(5))
        assert(analysis.percentageOfAnalysed > 0.0 && analysis.percentageOfAnalysed <= 1.0, analysis.percentageOfAnalysed.toString)
    }
  }

  test("array of objects in anyOf has $ref and no type Error anywhere") {
    val dao = newDao("oneofarray")
    try {
      dao.drop().result()
      dao.insertMany(Seq(Document("x" -> "text"), Document("x" -> Seq(Document("a" -> 1), Document("a" -> 2))))).result()
      val json = detect(dao)
      assert(json.contains("anyOf"), json)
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
