package dev.mongocamp.driver.mongodb.schema

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.mongodb.scala.Document

class SchemaExplorerReuseSuite extends munit.FunSuite {

  private val suffix                                   = System.nanoTime().toString
  private def newDao(name: String): MongoDAO[Document] = new MongoDAO[Document](TestDatabase.provider, s"schema_reuse_${name}_$suffix") {}

  test("a reused SchemaExplorer returns exactly the fields of each collection and does not change earlier results") {
    val first  = newDao("first")
    val second = newDao("second")
    try {
      first.drop().result()
      second.drop().result()
      first
        .insertMany(
          (1 to 10).map(
            i => Document("alpha" -> i, "bravo" -> s"b$i")
          )
        )
        .result()
      second
        .insertMany(
          (1 to 10).map(
            i => Document("delta" -> i, "echo" -> s"e$i")
          )
        )
        .result()

      val explorer      = new SchemaExplorer()
      val firstAnalysis = explorer.analyzeSchema(first)
      val firstNames    = firstAnalysis.fields.map(_.name).toList
      assertEquals(firstNames.toSet, Set("_id", "alpha", "bravo"))

      val secondAnalysis = explorer.analyzeSchema(second)
      assertEquals(secondAnalysis.fields.map(_.name).toSet, Set("_id", "delta", "echo"))
      assertEquals(firstAnalysis.fields.map(_.name).toList, firstNames, "the first result must not change by the second analysis")
    }
    finally {
      first.drop().result()
      second.drop().result()
    }
  }
}
