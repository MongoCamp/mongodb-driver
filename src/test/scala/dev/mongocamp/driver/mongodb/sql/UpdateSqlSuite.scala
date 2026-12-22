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

  test("update with a constant false comparison modifies nothing") {
    val selectResponse = MongoSqlQueryHolder("UPDATE universityGrades SET classId = 47 WHERE 1 = 0").run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.head.getLong("modifiedCount").toInt, 0)
    assertEquals(selectResponse.head.getLong("matchedCount").toInt, 0)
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
    assert(error.getMessage.contains("not for a document or array parameter"), error.getMessage)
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

  test("update pipeline with the table name after an alias is rejected") {
    assertRejected("UPDATE universityGrades g SET label = 'a' || universityGrades.classId WHERE studentId = 1", "unknown table or alias universityGrades")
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

  private def setField(studentId: Int, field: String, value: Any): Unit =
    TestDatabase.provider.dao("universityGrades").updateOne(Map("studentId" -> studentId), Map("$set" -> Map(field -> value))).result()

  private def concatText(field: String): String = {
    runUpdate(s"UPDATE universityGrades SET label = 'x' || $field WHERE studentId = 1")
    storedStudent(1).getString("label").getValue
  }

  test("CONCAT renders an array field as JSON text on every server version") {
    assertEquals(concatText("scores"), """x[{"score":1.2,"type":"test"},{"score":120,"type":"test1"}]""")
    setField(1, "arr", List(1, 2.5, "s", true, null, List(1)))
    assertEquals(concatText("arr"), """x[1,2.5,"s",true,null,[1]]""")
  }

  test("CONCAT renders a nested document with a quote and a backslash in a string") {
    setField(1, "doc", Map("x" -> "q\"t\\b\n", "y" -> Map("z" -> 1)))
    assertEquals(concatText("doc"), """x{"x":"q\"t\\b\n","y":{"z":1}}""")
  }

  test("CONCAT renders a date and an ObjectId inside of an array as quoted text") {
    setField(1, "arr", List(new java.util.Date(0), new ObjectId("000000000000000000000000")))
    assertEquals(concatText("arr"), """x["1970-01-01T00:00:00.000Z","000000000000000000000000"]""")
  }

  test("CONCAT renders an empty array and an empty document") {
    setField(1, "arr", List())
    setField(1, "doc", Map())
    assertEquals(concatText("arr"), "x[]")
    assertEquals(concatText("doc"), "x{}")
  }

  test("CONCAT of a binary field is an error of the server") {
    setField(1, "bin", new org.bson.types.Binary(Array[Byte](1, 2, 3)))
    val error = intercept[Exception](runUpdate("UPDATE universityGrades SET label = 'x' || bin WHERE studentId = 1"))
    assert(error.getMessage.contains("does not support the type"), error.getMessage)
  }

  test("CONCAT renders a long and a decimal in an array as they are") {
    setField(1, "arr", List(5L, new org.bson.types.Decimal128(new java.math.BigDecimal("1.50"))))
    assertEquals(concatText("arr"), "x[5,1.50]")
  }

  test("CONCAT writes a key with a quote and a backslash as valid JSON") {
    setField(1, "doc", Map("a\"b\\c" -> 1))
    assertEquals(concatText("doc"), "x{\"a\\\"b\\\\c\":1}")
  }

  test("CONCAT escapes control characters of a string in an array") {
    setField(1, "arr", List("\b\f\u0001\t/"))
    assertEquals(concatText("arr"), "x[\"\\b\\f\\u0001\\t/\"]")
  }

  test("CONCAT quotes NaN and Infinity in an array") {
    setField(1, "arr", List(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity))
    assertEquals(concatText("arr"), "x[\"NaN\",\"Infinity\",\"-Infinity\"]")
  }

  test("CONCAT renders a document in an array") {
    setField(1, "arr", List(Map("a" -> 1), Map("b" -> List(true))))
    assertEquals(concatText("arr"), "x[{\"a\":1},{\"b\":[true]}]")
  }

  test("CONCAT accepts 8 levels of nesting and rejects 9") {
    setField(1, "eight", List(List(List(List(List(List(List(List(1)))))))))
    assertEquals(concatText("eight"), "x[[[[[[[[1]]]]]]]]")
    setField(1, "nine", List(List(List(List(List(List(List(List(List(1))))))))))
    val error = intercept[Exception](runUpdate("UPDATE universityGrades SET label = 'x' || nine WHERE studentId = 1"))
    assert(error.getMessage.contains("CONCAT supports at most 8 levels of nesting"), error.getMessage)
  }

  test("select list CONCAT renders a document and an array with null") {
    setField(1, "doc", Map("a" -> 1, "b" -> Map("c" -> "d")))
    setField(1, "arr", List(1, null, "s"))
    val row = MongoSqlQueryHolder("select concat('t:', doc) as d, concat('t:', arr) as a from universityGrades where studentId = 1")
      .run(TestDatabase.provider)
      .resultList()
      .head
      .toBsonDocument
    assertEquals(row.getString("d").getValue, "t:{\"a\":1,\"b\":{\"c\":\"d\"}}")
    assertEquals(row.getString("a").getValue, "t:[1,null,\"s\"]")
  }

  private def insertAddress(): Unit = {
    TestDatabase.provider
      .dao("universityGrades")
      .updateOne(Map("studentId" -> 1), Map("$set" -> Map("address" -> Map("city" -> "Old", "zip" -> "123"), "billing" -> Map("city" -> "B"))))
      .result()
  }

  test("update SET address.city writes the nested field and keeps the rest") {
    insertAddress()
    runUpdate("UPDATE universityGrades SET address.city = 'x' WHERE studentId = 1")
    val stored = storedStudent(1)
    assertEquals(stored.getDocument("address").getString("city").getValue, "x")
    assertEquals(stored.getDocument("address").getString("zip").getValue, "123")
    assert(!stored.containsKey("city"))
  }

  test("update SET nested field with table name, alias and quotes") {
    insertAddress()
    runUpdate("UPDATE universityGrades SET universityGrades.address.city = 'a' WHERE studentId = 1")
    assertEquals(storedStudent(1).getDocument("address").getString("city").getValue, "a")
    runUpdate("UPDATE universityGrades g SET g.address.city = 'b' WHERE studentId = 1")
    assertEquals(storedStudent(1).getDocument("address").getString("city").getValue, "b")
    runUpdate("UPDATE universityGrades SET \"address\".\"city\" = 'c' WHERE studentId = 1")
    val stored = storedStudent(1)
    assertEquals(stored.getDocument("address").getString("city").getValue, "c")
    assert(!stored.containsKey("city"))
  }

  test("update SET two nested fields with the same last part") {
    insertAddress()
    runUpdate("UPDATE universityGrades SET address.city = 'x', billing.city = 'y' WHERE studentId = 1")
    runUpdate("UPDATE universityGrades SET (address.zip, billing.zip) = ('1', '2') WHERE studentId = 1")
    val stored = storedStudent(1)
    assertEquals(stored.getDocument("address").getString("city").getValue, "x")
    assertEquals(stored.getDocument("billing").getString("city").getValue, "y")
    assertEquals(stored.getDocument("billing").getString("zip").getValue, "2")
  }

  test("update SET with an operator path or overlapping targets is rejected") {
    assertRejected("UPDATE universityGrades SET address.$x = 1 WHERE studentId = 1", "not a valid field path")
    assertRejected("UPDATE universityGrades SET address = 'a', address.city = 'x' WHERE studentId = 1", "overlapping")
    assertRejected("UPDATE universityGrades SET address.city = 'x', address = 'a' WHERE studentId = 1", "overlapping")
    assertRejected("UPDATE universityGrades SET address.city = 'x', address.city = 'y' WHERE studentId = 1", "more than once")
  }

  test("update pipeline rejects a nested field") {
    val message = "a nested field in UPDATE SET is not supported together with CONCAT of columns; use two statements"
    assertRejected("UPDATE universityGrades SET address.label = 'a' || classId WHERE studentId = 1", message)
    assertRejected("UPDATE universityGrades SET address.city = 'x', label = 'a' || classId WHERE studentId = 1", message)
  }

  test("update pipeline writes a single part target that is a number") {
    runUpdate("UPDATE universityGrades SET \"0\" = 'a' || classId WHERE studentId = 1")
    assertEquals(storedStudent(1).getString("0").getValue, "a2")
  }

  test("update SET qualifier is compared ignoring the case, the table name after an alias is rejected") {
    insertAddress()
    runUpdate("UPDATE universityGrades SET UNIVERSITYGRADES.label = 'u' WHERE studentId = 1")
    assertEquals(storedStudent(1).getString("label").getValue, "u")
    runUpdate("UPDATE universityGrades g SET G.label = 'v' WHERE studentId = 1")
    assertEquals(storedStudent(1).getString("label").getValue, "v")
    assertRejected("UPDATE universityGrades g SET universityGrades.label = 'x' WHERE studentId = 1", "unknown table or alias universityGrades")
    assertRejected("UPDATE universityGrades g SET UNIVERSITYGRADES.label = 'x' WHERE studentId = 1", "unknown table or alias UNIVERSITYGRADES")
  }

  test("update SET on a table named like the first part drops the first part") {
    runUpdate("UPDATE universityGrades SET universityGrades.universityGrades.x = 'n' WHERE studentId = 1")
    assertEquals(storedStudent(1).getDocument("universityGrades").getString("x").getValue, "n")
  }

  test("update SET a.b and a.bc do not overlap") {
    runUpdate("UPDATE universityGrades SET a.b = 1, a.bc = 2 WHERE studentId = 1")
    val a = storedStudent(1).getDocument("a")
    assertEquals(a.getInt64("b").getValue, 1L)
    assertEquals(a.getInt64("bc").getValue, 2L)
  }

  test("update SET duplicates are found after the resolution") {
    assertRejected("UPDATE universityGrades SET address.city = 1, \"address\".\"city\" = 2 WHERE studentId = 1", "more than once")
    assertRejected("UPDATE universityGrades SET universityGrades.label = 1, label = 2 WHERE studentId = 1", "more than once")
  }

  test("update SET a single quoted target writes the field without quotes") {
    runUpdate("UPDATE universityGrades SET \"label\" = 'q' WHERE studentId = 1")
    val stored = storedStudent(1)
    assertEquals(stored.getString("label").getValue, "q")
    assert(!stored.containsKey("\"label\""))
  }

  test("update SET an array index (quoted, scores.\"0\".type) is a path in the classic update, the pipeline rejects it") {
    // JSqlParser reads an unquoted .0 as a decimal number, the statement scores.0.type is not parsable
    runUpdate("UPDATE universityGrades SET scores.\"0\".type = 'x' WHERE studentId = 1")
    assertEquals(storedStudent(1).getArray("scores").get(0).asDocument().getString("type").getValue, "x")
    assertRejected(
      "UPDATE universityGrades SET scores.\"0\".type = 'x', label = 'a' || classId WHERE studentId = 1",
      "a nested field in UPDATE SET is not supported together with CONCAT of columns; use two statements"
    )
  }

  test("update CONCAT rejects an array index in a column") {
    assertRejected("UPDATE universityGrades SET label = 'a' || scores.\"0\".type WHERE studentId = 1", "an array index is not supported in a column of CONCAT")
  }

  test("update SET with a schema prefix is a nested path") {
    runUpdate("UPDATE universityGrades SET db.universityGrades.x = 'n' WHERE studentId = 1")
    assertEquals(storedStudent(1).getDocument("db").getDocument("universityGrades").getString("x").getValue, "n")
  }

  test("update SET with a quoted table name drops the qualifier") {
    runUpdate("UPDATE \"universityGrades\" SET universityGrades.label = 'q' WHERE studentId = 1")
    assertEquals(storedStudent(1).getString("label").getValue, "q")
  }

  test("update CONCAT source with an alias in another case") {
    runUpdate("UPDATE universityGrades g SET label = 'a' || G.classId WHERE studentId = 1")
    assertEquals(storedStudent(1).getString("label").getValue, "a2")
  }

  test("update SET overlap inside a tuple is rejected") {
    assertRejected("UPDATE universityGrades SET (address, address.city) = ('a', 'b') WHERE studentId = 1", "overlapping")
  }

  test("update WHERE resolves the table qualifier like SET") {
    runUpdate("UPDATE universityGrades SET universityGrades.classId = 11 WHERE universityGrades.studentId = 1")
    assertEquals(storedStudent(1).getInt64("classId").getValue, 11L)
    runUpdate("UPDATE universityGrades SET classId = 12 WHERE UNIVERSITYGRADES.studentId = 1")
    assertEquals(storedStudent(1).getInt64("classId").getValue, 12L)
    runUpdate("UPDATE universityGrades SET classId = 13 WHERE \"universityGrades\".\"studentId\" = 1")
    assertEquals(storedStudent(1).getInt64("classId").getValue, 13L)
  }

  test("update WHERE resolves the alias and rejects the table name after an alias") {
    runUpdate("UPDATE universityGrades g SET g.classId = 21 WHERE g.studentId = 1")
    assertEquals(storedStudent(1).getInt64("classId").getValue, 21L)
    runUpdate("UPDATE universityGrades g SET classId = 22 WHERE G.studentId = 1 AND g.classId IN (21, 99) AND g.studentId BETWEEN 0 AND 5 AND g.label IS NULL")
    assertEquals(storedStudent(1).getInt64("classId").getValue, 22L)
    assertRejected("UPDATE universityGrades g SET classId = 1 WHERE universityGrades.studentId = 1", "unknown table or alias universityGrades")
  }

  test("update WHERE keeps a nested path and resolves quotes") {
    insertAddress()
    runUpdate("UPDATE universityGrades SET label = 'n' WHERE address.city = 'Old'")
    assertEquals(storedStudent(1).getString("label").getValue, "n")
    runUpdate("UPDATE universityGrades SET label = 'q' WHERE \"address\".\"city\" = 'Old'")
    assertEquals(storedStudent(1).getString("label").getValue, "q")
    runUpdate("UPDATE universityGrades g SET label = 'r' WHERE g.address.city LIKE 'Ol%'")
    assertEquals(storedStudent(1).getString("label").getValue, "r")
  }

  test("update WHERE rejects an operator or an empty segment in a column") {
    assertRejected("UPDATE universityGrades g SET classId = 1 WHERE g.$x = 1", "not a valid field path")
    assertRejected("UPDATE universityGrades SET classId = 1 WHERE address.$x = 1", "not a valid field path")
  }

  test("update WHERE with OR, NOT and the other forms resolves the qualifier") {
    runUpdate("UPDATE universityGrades g SET label = 'a' WHERE g.studentId = 1 OR g.studentId = 99")
    assertEquals(storedStudent(1).getString("label").getValue, "a")
    runUpdate(
      "UPDATE universityGrades g SET label = 'b' WHERE NOT g.studentId = 2 AND g.studentId NOT IN (2, 3) AND g.label IS NOT NULL AND g.studentId NOT BETWEEN 5 AND 9"
    )
    assertEquals(storedStudent(1).getString("label").getValue, "b")
    assertRejected(
      "UPDATE universityGrades g SET label = 'x' WHERE g.studentId = 1 OR universityGrades.studentId = 2",
      "unknown table or alias universityGrades"
    )
  }

  test("update WHERE with a concatenation on the left side is still rejected") {
    assertRejected("UPDATE universityGrades g SET label = 'x' WHERE 'a' || 'b' = g.label", "only supported on the right side")
  }

  test("update unescapes a doubled quote in SET and WHERE") {
    TestDatabase.provider.dao("universityGrades").updateOne(Map("studentId" -> 1), Map("$set" -> Map("x\"y" -> 1))).result()
    runUpdate("UPDATE universityGrades SET \"x\"\"y\" = 2 WHERE \"x\"\"y\" = 1")
    assertEquals(storedStudent(1).getInt64("x\"y").getValue, 2L)
    assert(!storedStudent(1).containsKey("x\"\"y"))
  }

  test("update with a JOIN, FROM, LIMIT or ORDER BY is rejected") {
    assertRejected("UPDATE universityGrades g JOIN other o ON g.id = o.id SET g.label = 'x'", "JOIN")
    assertRejected("UPDATE universityGrades SET label = 'x' FROM other WHERE studentId = 1", "FROM")
    assertRejected("UPDATE universityGrades SET label = 'x' WHERE studentId = 1 LIMIT 1", "LIMIT")
    assertRejected("UPDATE universityGrades SET label = 'x' WHERE studentId = 1 ORDER BY classId", "ORDER BY")
  }

  test("update resolves a quoted alias with a doubled quote") {
    val dao = TestDatabase.provider.dao("update_doubled_quote")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("a" -> 0, "k" -> 1)).result()
    try {
      runUpdate("UPDATE update_doubled_quote \"q\"\"r\" SET \"q\"\"r\".a = 1 WHERE \"q\"\"r\".a = 0")
      assertEquals(dao.find().result().toBsonDocument.getInt64("a").getValue, 1L)
    }
    finally dao.drop().result()
  }

  test("delete unescapes a doubled quote in WHERE") {
    val dao = TestDatabase.provider.dao("delete_doubled_quote")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("x\"y" -> 1)).result()
    try {
      val deleted = runUpdate("DELETE FROM delete_doubled_quote WHERE \"x\"\"y\" = 1")
      assertEquals(deleted.getInt64("deletedCount").getValue, 1L)
    }
    finally dao.drop().result()
  }

  test("update stores a double-quoted value as text") {
    val collection                   = TestDatabase.provider.collection("universityGrades")
    def stored(): org.bson.BsonValue = collection.find(org.mongodb.scala.model.Filters.equal("studentId", 1)).resultList().head.toBsonDocument.get("label")
    runUpdate("UPDATE universityGrades SET label = \"abc\" WHERE studentId = 1")
    assertEquals(stored().asString().getValue, "abc")
    runUpdate("UPDATE universityGrades SET label = \"123\" WHERE studentId = 1")
    assertEquals(stored().asString().getValue, "123")
    runUpdate("UPDATE universityGrades SET label = \"true\" WHERE studentId = 1")
    assertEquals(stored().asString().getValue, "true")
  }

  test("update WHERE rejects functions and expressions on the left side and changes nothing") {
    val before = storedStudent(1)
    List(
      "UPDATE universityGrades SET label = 'x' WHERE lower(label) IS NULL",
      "UPDATE universityGrades SET label = 'x' WHERE lower(label) = 'y'",
      "UPDATE universityGrades SET label = 'x' WHERE studentId + 1 = 2",
      "UPDATE universityGrades SET label = 'x' WHERE CAST(studentId AS VARCHAR) = '1'"
    ).foreach(
      sql => assertRejected(sql, "in WHERE are not supported")
    )
    assertEquals(storedStudent(1), before)
  }

  test("update with a schema-qualified column is the column of the table") {
    val dao = TestDatabase.provider.dao("db:update_schema")
    dao.drop().resultList()
    try {
      dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("x" -> 1, "y" -> 0)).result()
      val result =
        MongoSqlQueryHolder("UPDATE db.update_schema SET db.update_schema.y = 5 WHERE DB.Update_Schema.x = 1").run(TestDatabase.provider).resultList().head
      assertEquals(result.getLong("modifiedCount").toInt, 1)
      assertEquals(dao.find().result().toBsonDocument.getInt64("y").getValue, 5L)
    }
    finally dao.drop().resultList()
  }

  test("update where a literal or a parameter on the left is rejected and changes nothing") {
    assertRejected("UPDATE universityGrades SET classId = 1 WHERE 1 = studentId", "must be a column")
    assertRejected("UPDATE universityGrades SET classId = 1 WHERE NULL IS NULL", "must be a column")
    intercept[Exception](MongoSqlQueryHolder("UPDATE universityGrades SET classId = 1 WHERE ? = studentId"))
  }
}
