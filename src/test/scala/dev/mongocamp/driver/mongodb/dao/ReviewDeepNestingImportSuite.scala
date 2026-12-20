package dev.mongocamp.driver.mongodb.dao

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.MongoImplicits
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.mongodb.scala.Document
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** RED (J): a deeply nested line is reported as IllegalArgumentException with its line number instead of a StackOverflowError. */
class ReviewDeepNestingImportSuite extends munit.FunSuite with MongoImplicits {

  private val maxWait = 5.minutes

  test("importJsonFile reports a deeply nested line 2 as IllegalArgumentException and imports nothing") {
    val dao = new MongoDAO[Document](TestDatabase.provider, "import-json-deep-nesting") {}
    dao.drop().result(maxWait)
    val path = Files.createTempFile("import-json-deep-", ".json")
    try {
      val deep = "[" * 100000 + "]" * 100000
      Files.write(path, Seq("""{ "_id" : 1 }""", deep).asJava, StandardCharsets.UTF_8)
      val e = intercept[IllegalArgumentException](dao.importJsonFile(File(path)))
      assert(e.getMessage.contains("line 2"), e.getMessage)
      assertEquals(dao.count().result(maxWait), 0L)
    }
    finally {
      Files.deleteIfExists(path)
      dao.drop().result(maxWait)
    }
  }
}
