package dev.mongocamp.driver.mongodb.schema

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.mongodb.scala.Document

class SchemaDefinitionNameSuite extends munit.FunSuite {

  private def detect(collection: String, documents: Document*): JsonSchema = {
    val dao = new MongoDAO[Document](TestDatabase.provider, collection) {}
    dao.drop().result()
    try {
      dao.insertMany(documents).result()
      val schema = new SchemaExplorer().detectSchema(dao)
      val refs   = "\"\\$ref\":\"#/\\$defs/([^\"]*)\"".r.findAllMatchIn(schema.toJson).map(_.group(1)).toList
      assertEquals(refs.toSet, schema.`$defs`.keySet)
      assert(!schema.`$defs`.contains(""))
      schema
    }
    finally dao.drop().result()
  }

  test("nested fields of the same name are numbered by the uses of the name") {
    val nested = (1 to 6).foldLeft(Document("value" -> 1)) {
      (inner, _) => Document("level" -> inner)
    }
    assertEquals(detect("schemaNames", nested).`$defs`.keySet, Set("SchemaNames", "Level") ++ (1 to 5).map("Level_" + _))
  }

  test("names without letters are called Object") {
    val byId   = Document((1000 until 1500).map(_.toString -> Document("a" -> 1).toBsonDocument))
    val schema = detect("schemaNames", Document("byId" -> byId))
    assertEquals(schema.`$defs`.keySet, Set("SchemaNames", "ById", "Object") ++ (1 to 499).map("Object_" + _))
  }

  test("a collection name without letters is called Object") {
    val schema = detect("2024", Document("1" -> Document("a" -> 1)))
    assertEquals(schema.`$ref`, "#/$defs/Object")
    assertEquals(schema.`$defs`.keySet, Set("Object", "Object_1"))
  }

  test("a field that is no object does not use up a number") {
    val schema = detect("schemaNames", Document("a" -> Document("item" -> 1), "b" -> Document("item" -> Document("x" -> 1))))
    assertEquals(schema.`$defs`.keySet, Set("SchemaNames", "A", "B", "Item"))
  }
}
