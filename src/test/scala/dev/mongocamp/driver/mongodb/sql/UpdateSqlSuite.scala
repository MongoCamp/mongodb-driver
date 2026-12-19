package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.model.Grade
import dev.mongocamp.driver.mongodb.model.Score
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.test.UniversityDatabase.GradeDAO
import munit.FunSuite
import org.bson.types.ObjectId
import org.mongodb.scala.documentToUntypedDocument

class UpdateSqlSuite extends FunSuite {

  override def beforeEach(context: BeforeEach): Unit = {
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
  }

  test("update single document") {
    val queryConverter = MongoSqlQueryHolder("UPDATE universityGrades SET column1 = 'hello', classId = 47 WHERE studentId = 1;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    assertEquals(selectResponse.head.getLong("modifiedCount").toInt, 1)
    assertEquals(selectResponse.head.getLong("matchedCount").toInt, 1)
    val grade = GradeDAO.find(Map("studentId" -> 1)).result()
    assertEquals(grade.classId.toInt, 47)
    val documents = TestDatabase.provider.dao("universityGrades").find(Map("studentId" -> 1)).result()
    assertEquals(documents.getLong("classId").toInt, 47)
    assertEquals(documents.getStringValue("column1"), "hello")
  }

  test("update all") {
    val queryConverter = MongoSqlQueryHolder("UPDATE universityGrades SET column1 = 'hello', classId = 47;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    assertEquals(selectResponse.head.getLong("modifiedCount").toInt, 3)
    assertEquals(selectResponse.head.getLong("matchedCount").toInt, 3)
    val grade = GradeDAO.find(Map("studentId" -> 1)).result()
    assertEquals(grade.classId.toInt, 47)
    val documents = TestDatabase.provider.dao("universityGrades").find(Map("studentId" -> 1)).result()
    assertEquals(documents.getLong("classId").toInt, 47)
    assertEquals(documents.getStringValue("column1"), "hello")
  }

  test("update multiple with or") {
    val queryConverter = MongoSqlQueryHolder("UPDATE universityGrades SET column1 = 'hello', classId = 47 WHERE classId = 4 or classId = 7;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    assertEquals(selectResponse.head.getLong("modifiedCount").toInt, 2)
    assertEquals(selectResponse.head.getLong("matchedCount").toInt, 2)
    val grade = GradeDAO.find(Map("studentId" -> 2)).result()
    assertEquals(grade.classId.toInt, 47)
    val documents = TestDatabase.provider.dao("universityGrades").find(Map("studentId" -> 2)).result()
    assertEquals(documents.getLong("classId").toInt, 47)
    assertEquals(documents.getStringValue("column1"), "hello")
  }

  private def storedStudent(studentId: Int): org.bson.BsonDocument =
    TestDatabase.provider.dao("universityGrades").find(Map("studentId" -> studentId)).result().toBsonDocument

  private def assertRejected(sql: String, message: String): Unit = {
    val error = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
    assert(error.getMessage.contains(message), error.getMessage)
  }

  test("update with a column listed twice is rejected") {
    assertRejected("UPDATE universityGrades SET classId = 1, classId = 2 WHERE studentId = 1", "more than once")
    assertRejected("UPDATE universityGrades SET (classId, classId) = (1, 2) WHERE studentId = 1", "more than once")
  }

  test("update with a different number of columns and values is rejected") {
    assertRejected("UPDATE universityGrades SET (classId, label) = (1) WHERE studentId = 1", "UPDATE SET has 2 columns but 1 values")
    assertRejected("UPDATE universityGrades SET (classId) = (1, 2) WHERE studentId = 1", "UPDATE SET has 1 columns but 2 values")
  }

  test("update with || and CONCAT of literals stores the text") {
    MongoSqlQueryHolder("UPDATE universityGrades SET label = 'a' || 'b', other = CONCAT('a', 1) WHERE studentId = 1").run(TestDatabase.provider).resultList()
    val stored = storedStudent(1)
    assertEquals(stored.getString("label").getValue, "ab")
    assertEquals(stored.getString("other").getValue, "a1")
  }

  test("update with || and CONCAT of literals and NULL stores NULL") {
    MongoSqlQueryHolder("UPDATE universityGrades SET label = 'a' || NULL WHERE studentId = 1").run(TestDatabase.provider).resultList()
    assert(storedStudent(1).get("label").isNull)
  }

  test("update with a document or array parameter in CONCAT is rejected") {
    val error = intercept[IllegalArgumentException](
      MongoSqlQueryHolder.parseUncached(
        "UPDATE universityGrades SET label = 'a' || :mongocamp_p1 WHERE studentId = 1",
        Map("mongocamp_p1" -> new org.bson.BsonDocument("k", new org.bson.BsonInt32(1)))
      )
    )
    assert(error.getMessage.contains("not for document or array parameters"), error.getMessage)
  }

  test("update with a column in || runs as an update pipeline") {
    MongoSqlQueryHolder("UPDATE universityGrades SET label = 'Main' || ' ' || classId WHERE studentId = 1").run(TestDatabase.provider).resultList()
    assertEquals(storedStudent(1).getString("label").getValue, "Main 2")
    assert(!storedStudent(2).containsKey("label"))
  }

  test("update with CONCAT of columns merges two columns") {
    MongoSqlQueryHolder("UPDATE universityGrades SET label = CONCAT(studentId, ' ', classId)").run(TestDatabase.provider).resultList()
    assertEquals(storedStudent(1).getString("label").getValue, "1 2")
    assertEquals(storedStudent(3).getString("label").getValue, "3 7")
  }

  test("update with a column that does not exist in CONCAT stores NULL") {
    MongoSqlQueryHolder("UPDATE universityGrades SET label = 'a' || missingColumn WHERE studentId = 1").run(TestDatabase.provider).resultList()
    assert(storedStudent(1).get("label").isNull)
  }

  test("update pipeline stores a text with a leading $ as text") {
    MongoSqlQueryHolder("UPDATE universityGrades SET label = '$' || classId, other = '$classId' WHERE studentId = 1").run(TestDatabase.provider).resultList()
    val stored = storedStudent(1)
    assertEquals(stored.getString("label").getValue, "$2")
    assertEquals(stored.getString("other").getValue, "$classId")
  }

  test("update pipeline stores a document parameter of another field as it is") {
    val holder = MongoSqlQueryHolder.parseUncached(
      "UPDATE universityGrades SET label = 'a' || classId, meta = :mongocamp_p1 WHERE studentId = 1",
      Map("mongocamp_p1" -> new org.bson.BsonDocument("ref", new org.bson.BsonString("$classId")))
    )
    holder.run(TestDatabase.provider).resultList()
    val stored = storedStudent(1)
    assertEquals(stored.getString("label").getValue, "a2")
    assertEquals(stored.getDocument("meta").getString("ref").getValue, "$classId")
  }

  private def runUpdate(sql: String): org.bson.BsonDocument =
    MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().head.toBsonDocument

  test("update with a subquery in SET is rejected") {
    assertRejected("UPDATE universityGrades SET (classId, label) = (SELECT 1, 2) WHERE studentId = 1", "subquery in UPDATE SET is not supported")
  }

  test("update pipeline stores NULL as a literal null") {
    runUpdate("UPDATE universityGrades SET other = NULL, label = 'x' || classId WHERE studentId = 1")
    val stored = storedStudent(1)
    assert(stored.get("other").isNull)
    assertEquals(stored.getString("label").getValue, "x2")
  }

  test("a NULL argument in front of a column gives NULL") {
    runUpdate("UPDATE universityGrades SET label = 'a' || NULL || classId WHERE studentId = 1")
    assert(storedStudent(1).get("label").isNull)
  }

  test("update pipeline keeps the type of a date value") {
    runUpdate("UPDATE universityGrades SET created = CURRENT_TIMESTAMP, label = 'a' || classId WHERE studentId = 1")
    val stored = storedStudent(1)
    assert(stored.get("created").isDateTime, stored.get("created"))
    assertEquals(stored.getString("label").getValue, "a2")
  }

  test("the same update pipeline a second time modifies nothing") {
    val sql = "UPDATE universityGrades SET label = 'a' || classId WHERE studentId = 1"
    assertEquals(runUpdate(sql).getNumber("modifiedCount").longValue(), 1L)
    assertEquals(runUpdate(sql).getNumber("modifiedCount").longValue(), 0L)
  }

  test("update pipeline reads the column through an alias or the table name") {
    runUpdate("UPDATE universityGrades g SET label = g.classId || '' WHERE studentId = 1")
    assertEquals(storedStudent(1).getString("label").getValue, "2")
    runUpdate("UPDATE universityGrades SET label = universityGrades.classId || '-' WHERE studentId = 2")
    assertEquals(storedStudent(2).getString("label").getValue, "4-")
  }

  test("update pipeline reads a quoted column, the parser does not read it as a string literal") {
    runUpdate("UPDATE universityGrades SET label = 'a' || \"classId\" WHERE studentId = 1")
    assertEquals(storedStudent(1).getString("label").getValue, "a2")
  }

  test("update pipeline with a qualifier that is no alias reads a nested path") {
    runUpdate("UPDATE universityGrades g SET label = 'a' || universityGrades.classId WHERE studentId = 1")
    assert(storedStudent(1).get("label").isNull)
  }

  test("update pipeline rejects a field path that is an operator") {
    assertRejected("UPDATE universityGrades SET label = 'a' || \"$classId\" WHERE studentId = 1", "not a valid field path")
  }

  test("a SET value without CONCAT is the text of the column name, with || the field is read") {
    runUpdate("UPDATE universityGrades SET label = classId, other = classId || '' WHERE studentId = 1")
    val stored = storedStudent(1)
    assertEquals(stored.getString("label").getValue, "classId")
    assertEquals(stored.getString("other").getValue, "2")
  }

  test("CONCAT converts a double and a date field to text") {
    runUpdate("UPDATE universityGrades SET dbl = 1.0, created = CURRENT_TIMESTAMP WHERE studentId = 1")
    runUpdate("UPDATE universityGrades SET label = CONCAT(dbl, ' ', created) WHERE studentId = 1")
    val label = storedStudent(1).getString("label").getValue
    assert(label.matches("""1 \d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z"""), label)
  }

  test("CONCAT of an array field is an error of the server") {
    intercept[Exception](runUpdate("UPDATE universityGrades SET label = 'x' || scores WHERE studentId = 1"))
  }

}
