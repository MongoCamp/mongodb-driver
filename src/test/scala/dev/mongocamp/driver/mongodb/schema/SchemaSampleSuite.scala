package dev.mongocamp.driver.mongodb.schema

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.mongodb.scala.documentToUntypedDocument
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
}
