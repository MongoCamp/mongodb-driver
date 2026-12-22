package dev.mongocamp.driver.mongodb.sql

import com.mongodb.client.model.IndexOptions
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.model.Grade
import dev.mongocamp.driver.mongodb.model.Score
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.test.UniversityDatabase.GradeDAO
import java.sql.SQLException
import org.bson.types.ObjectId
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.model.Sorts.ascending
import org.mongodb.scala.Document

class OtherSqlSuite extends BasePersonSuite {

  def prepareDatabase(): Unit = {
    GradeDAO.drop().result()
    GradeDAO
      .insertMany(
        List(
          Grade(new ObjectId(), 1, 2, List(Score(1.20, "test"), Score(120, "test1"))),
          Grade(new ObjectId(), 2, 4, List(Score(10, "test2"), Score(20, "test3"))),
          Grade(new ObjectId(), 3, 7, List(Score(10, "test4"), Score(20, "test5")))
        )
      )
      .result()
    GradeDAO.createIndex(ascending("studentId"), new IndexOptions().name("student_idx")).result()
  }

  test("drop collection") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("Drop table universityGrades;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    val grade = GradeDAO.count(Map("studentId" -> 1)).result()
    assertEquals(grade, 0L)
    val collections = TestDatabase.provider.collectionNames()
    assert(!collections.contains("universityGrades"))
  }

  test("catch sql error on converting sql") {
    prepareDatabase()
    var errorCaught = false
    try MongoSqlQueryHolder("blub from universityGrades;")
    catch {
      case _: SQLException =>
        errorCaught = true
    }
    assertEquals(errorCaught, true)
  }

  test("truncate collection") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("TRUNCATE TABLE universityGrades;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    val grade = GradeDAO.count(Map("studentId" -> 1)).result()
    assertEquals(grade, 0L)
    val collections = TestDatabase.provider.collectionNames()
    assert(collections.contains("universityGrades"))
  }

  test("create index") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("CREATE INDEX idx_name ON people (name);")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assertEquals(selectResponse.head.getStringValue("indexName"), "idx_name")
    val indices = TestDatabase.provider.collection("people").listIndexes().resultList()
    assert(indices.exists(_.getString("name") == "idx_name"))
  }

  test("create unique index") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("CREATE unique INDEX uidx_name ON people (email);")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assertEquals(selectResponse.head.getStringValue("indexName"), "uidx_name")
    val indices = TestDatabase.provider.collection("people").listIndexes().resultList()
    assert(indices.exists(_.getString("name") == "uidx_name"))
    assertEquals(indices.find(_.getString("name") == "uidx_name").flatMap(_.get("unique")).exists(_.asBoolean().getValue), true)
  }

  test("create index with multi") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("CREATE INDEX idx_multiname ON people (name, gender);")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assertEquals(selectResponse.head.getStringValue("indexName"), "idx_multiname")
    val indices = TestDatabase.provider.collection("people").listIndexes().resultList()
    assert(indices.exists(_.getString("name") == "idx_multiname"))
  }

  test("create index with quoted names") {
    val collectionName = "index_quoted_names"
    TestDatabase.provider.collection(collectionName).drop().result()
    TestDatabase.provider.collection(collectionName).insertOne(Document("name" -> "a", "gender" -> "m")).result()
    MongoSqlQueryHolder(s"CREATE INDEX \"idx_quoted\" ON $collectionName (\"name\", `gender`);").run(TestDatabase.provider).resultList()
    val index = TestDatabase.provider.collection(collectionName).listIndexes().resultList().find(_.getString("name") == "idx_quoted")
    assertEquals(index.map(_.toBsonDocument.getDocument("key").keySet.toArray.toList.map(_.toString)), Some(List("name", "gender")))
    TestDatabase.provider.collection(collectionName).drop().result()
  }

  test("characterization: JSqlParser does not parse a dotted column in CREATE INDEX") {
    intercept[SQLException](MongoSqlQueryHolder("CREATE INDEX idx_nested ON index_quoted_nested (\"address\".\"city\");"))
  }

  test("drop index") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("DROP INDEX universityGrades.student_idx;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assertEquals(selectResponse.head.getStringValue("indexName"), "student_idx")
    val indices = TestDatabase.provider.collection("universityGrades").listIndexes().resultList()
    assertEquals(indices.find(_.getString("name") == "student_idx"), None)
  }

  test("show tables") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("show tables;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.nonEmpty, true)
    val filteredDocuments = selectResponse.filter(
      d => d.getStringValue("name").equalsIgnoreCase("people")
    )
    assertEquals(filteredDocuments.head.getStringValue("name"), "people")
  }

  test("show databases") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("SHOW DATABASES;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assert(selectResponse.nonEmpty)
  }

  test("show schemas") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("SHOW SCHEMAS;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.nonEmpty, true)
  }

  test("show databases") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("SHOW databases;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.nonEmpty, true)
  }

  test("show schemas again") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("show SCHEMAS;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.nonEmpty, true)
  }

  test("drop index on a quoted collection name") {
    val dao = TestDatabase.provider.dao("drop_idx\"q")
    dao.drop().resultList()
    try {
      dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("a" -> 1)).resultList()
      val collection = TestDatabase.provider.collection("drop_idx\"q")
      collection.createIndex(ascending("a"), new IndexOptions().name("idx_q")).resultList()
      assert(collection.listIndexes().resultList().exists(_.getString("name") == "idx_q"))
      val response = MongoSqlQueryHolder("DROP INDEX \"drop_idx\"\"q\".idx_q").run(TestDatabase.provider).resultList()
      assertEquals(response.head.getStringValue("indexName"), "idx_q")
      assertEquals(collection.listIndexes().resultList().find(_.getString("name") == "idx_q"), None)
    }
    finally dao.drop().resultList()
  }

  test("an unknown SHOW command is rejected at construction") {
    intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](MongoSqlQueryHolder("SHOW FOO"))
  }

  private def indexOf(collectionName: String, name: String) =
    TestDatabase.provider.collection(collectionName).listIndexes().resultList().find(_.getString("name") == name).get.toBsonDocument

  test("H1 UNIQUE is case insensitive, also in lower case") {
    val collectionName = "h1_unique_index"
    TestDatabase.provider.collection(collectionName).drop().result()
    TestDatabase.provider.collection(collectionName).insertOne(Document("id" -> 1)).result()
    MongoSqlQueryHolder(s"create unique index h1_lower on $collectionName (id)").run(TestDatabase.provider).resultList()
    assertEquals(indexOf(collectionName, "h1_lower").getBoolean("unique").getValue, true)
    TestDatabase.provider.collection(collectionName).drop().result()
  }

  test("H1 DESC makes a column of the index descending") {
    val collectionName = "h1_desc_index"
    TestDatabase.provider.collection(collectionName).drop().result()
    TestDatabase.provider.collection(collectionName).insertOne(Document("a" -> 1, "b" -> 2)).result()
    MongoSqlQueryHolder(s"CREATE INDEX h1_desc ON $collectionName (a DESC, b ASC)").run(TestDatabase.provider).resultList()
    val key = indexOf(collectionName, "h1_desc").getDocument("key")
    assertEquals(key.getNumber("a").intValue(), -1)
    assertEquals(key.getNumber("b").intValue(), 1)
    TestDatabase.provider.collection(collectionName).drop().result()
  }

  test("H1 another index type or a USING method is rejected") {
    List(
      "CREATE INDEX i ON people USING HASH (name)",
      "CREATE INDEX i ON people (name) USING HASH",
      "CREATE FULLTEXT INDEX i ON people (name)",
      "CREATE SPATIAL INDEX i ON people (name)"
    ).foreach {
      sql =>
        val outcome = scala.util.Try(MongoSqlQueryHolder(sql))
        assert(
          outcome.failed.toOption.exists(
            e => e.isInstanceOf[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException] || e.isInstanceOf[SQLException]
          ),
          s"$sql: $outcome"
        )
    }
    intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](MongoSqlQueryHolder("CREATE FULLTEXT INDEX i ON people (name)"))
  }

  test("H2 TRUNCATE of more than one table is rejected") {
    val e = intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](MongoSqlQueryHolder("TRUNCATE TABLE universityGrades, people"))
    assert(e.getMessage.contains("TRUNCATE"), e.getMessage)
  }

  test("H2 CREATE TABLE AS SELECT is rejected") {
    val e = intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](
      MongoSqlQueryHolder("CREATE TABLE copy_of_people AS SELECT * FROM people")
    )
    assert(e.getMessage.contains("CREATE TABLE ... AS SELECT"), e.getMessage)
  }
}
