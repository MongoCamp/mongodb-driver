package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.model.Grade
import dev.mongocamp.driver.mongodb.model.Score
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.test.UniversityDatabase.GradeDAO
import dev.mongocamp.driver.mongodb.GenericObservable
import org.bson.types.ObjectId
import org.mongodb.scala.documentToUntypedDocument

class DeleteSqlSuite extends munit.FunSuite {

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
  }

  test("delete with where") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("DELETE FROM universityGrades WHERE studentId = 1;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    assertEquals(selectResponse.head.getLong("deletedCount").toLong, 1L)
    val documents = GradeDAO.count().result()
    assertEquals(documents, 2L)
  }

  test("delete all") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("DELETE FROM universityGrades;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"))
    assertEquals(selectResponse.head.getLong("deletedCount").toLong, 3L)
    val documents = GradeDAO.count().result()
    assertEquals(documents, 0L)
  }

  test("delete all with or") {
    prepareDatabase()
    val queryConverter = MongoSqlQueryHolder("DELETE FROM universityGrades WHERE classId = 4 or classId = 7;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    assert(selectResponse.head.getBoolean("wasAcknowledged"), true)
    assertEquals(selectResponse.head.getLong("deletedCount").toLong, 2L)
    val documents = GradeDAO.count().result()
    assertEquals(documents, 1L)
  }

  private def concatCollection(): Unit = {
    val dao = TestDatabase.provider.dao("delete_concat")
    dao.drop().resultList()
    List("ab", "c", "a1", "a").foreach(
      v => MongoSqlQueryHolder(s"INSERT INTO delete_concat (name) VALUES ('$v')").run(TestDatabase.provider).resultList()
    )
    MongoSqlQueryHolder("INSERT INTO delete_concat (other) VALUES ('x')").run(TestDatabase.provider).resultList()
  }

  private def deletedCount(sql: String): Long = {
    concatCollection()
    MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().head.getLong("deletedCount").toLong
  }

  test("delete where compares with the concatenation of literals") {
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name = 'a' || 'b'"), 1L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name = CONCAT('a', 1)"), 1L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name = ('a' || 'b')"), 1L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name IN ('a' || 'b', 'c')"), 2L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name BETWEEN 'a' || '0' AND 'a' || '5'"), 1L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name LIKE 'a' || '%'"), 3L)
  }

  private def rowCount(sql: String): Int = {
    concatCollection()
    MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().size
  }

  private def assertInvalid(sql: String, message: String): Unit = {
    val error = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
    assert(error.getMessage.contains(message), error.getMessage)
  }

  test("delete where a NULL concatenation is rejected, NULL itself compares with null") {
    // `$eq: null` matches a missing field: IS NULL does that on purpose, a concatenation with a NULL argument would match by accident, so it is rejected
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name IS NULL"), 1L)
    assertInvalid("DELETE FROM delete_concat WHERE name = 'a' || NULL", "evaluates to NULL")
    assertInvalid("DELETE FROM delete_concat WHERE name LIKE 'a' || NULL", "evaluates to NULL")
  }

  test("where compares with a concatenation using every operator") {
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name <> 'a' || 'b'"), 4L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name > 'a' || 'b'"), 1L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name <= 'a' || 'b'"), 3L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name NOT BETWEEN 'a' || '0' AND 'a' || '5'"), 3L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name NOT IN ('a' || 'b', 'c')"), 3L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE NOT (name = 'a' || 'b')"), 4L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name = 'a' || 'b' OR name = 'c'"), 2L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name = 'a' || 'b' AND other IS NULL"), 1L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name NOT LIKE 'a' || '%'"), 2L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name ILIKE 'A' || '%'"), 3L)
  }

  test("LIKE takes a parenthesed pattern and the escape applies to the concatenated pattern") {
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name LIKE ('a' || '%')"), 3L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE name LIKE ('ab')"), 1L)
    concatCollection()
    MongoSqlQueryHolder("INSERT INTO delete_concat (name) VALUES ('a%')").run(TestDatabase.provider).resultList()
    // the pattern is a\%: the % is a literal
    val sql = """DELETE FROM delete_concat WHERE name LIKE 'a\' || '%' ESCAPE '\'"""
    assertEquals(MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().head.getLong("deletedCount").toLong, 1L)
  }

  test("a parenthesed value works in a comparison and in IN") {
    concatCollection()
    List(5, 1, 2).foreach(
      n => MongoSqlQueryHolder(s"INSERT INTO delete_concat (n) VALUES ($n)").run(TestDatabase.provider).resultList()
    )
    assertEquals(MongoSqlQueryHolder("SELECT n FROM delete_concat WHERE n = (5)").run(TestDatabase.provider).resultList().size, 1)
    assertEquals(MongoSqlQueryHolder("SELECT n FROM delete_concat WHERE n IN ((1), 2)").run(TestDatabase.provider).resultList().size, 2)
  }

  test("select, update and having use the concatenation too") {
    assertEquals(rowCount("SELECT name FROM delete_concat WHERE name = 'a' || 'b'"), 1)
    concatCollection()
    MongoSqlQueryHolder("UPDATE delete_concat SET other = 'y' WHERE name = 'a' || 'b'").run(TestDatabase.provider).resultList()
    assertEquals(MongoSqlQueryHolder("SELECT name FROM delete_concat WHERE other = 'y'").run(TestDatabase.provider).resultList().size, 1)
    assertEquals(rowCount("SELECT name, max(name) FROM delete_concat GROUP BY name HAVING max(name) = CONCAT('a', 'b')"), 1)
    assertEquals(rowCount("SELECT name, max(name) FROM delete_concat GROUP BY name HAVING max(name) = 'a' || 'b'"), 1)
    assertEquals(rowCount("SELECT name, max(name) FROM delete_concat GROUP BY name HAVING max(name) LIKE CONCAT('a', '%')"), 3)
    assertEquals(rowCount("SELECT name, max(name) FROM delete_concat GROUP BY name HAVING max(name) LIKE 'a' || '%'"), 3)
  }

  test("a concatenation on the left side of a comparison is rejected") {
    assertInvalid("DELETE FROM delete_concat WHERE 'a' || 'b' = name", "right side of a comparison")
    assertInvalid("DELETE FROM delete_concat WHERE name || 'x' = 'abx'", "right side of a comparison")
    assertInvalid("DELETE FROM delete_concat WHERE CONCAT('a', 'b') = name", "right side of a comparison")
  }

  test("delete where rejects a column, a placeholder or a date in a concatenation") {
    List(
      "DELETE FROM delete_concat WHERE name = 'a' || other"                                 -> "only supported for literals",
      "DELETE FROM delete_concat WHERE name = CONCAT('a', other)"                           -> "only supported for literals",
      "DELETE FROM delete_concat WHERE name = CONCAT('a', :mongocamp_p1)"                   -> "only supported for literals",
      "DELETE FROM delete_concat WHERE name = 'a' || ?"                                     -> "unbound parameter",
      "DELETE FROM delete_concat WHERE name = 'a' || -other"                                -> "number literals",
      "DELETE FROM delete_concat WHERE name = CONCAT('a', TIMESTAMP '2020-01-01 00:00:00')" -> "date and time"
    ).foreach {
      case (sql, message) =>
        val error = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        assert(error.getMessage.contains(message), error.getMessage)
    }
  }

  test("CONCAT in the select list is computed") {
    concatCollection()
    val result = MongoSqlQueryHolder("SELECT CONCAT(name, 'x') AS c FROM delete_concat WHERE name = 'ab'").run(TestDatabase.provider).resultList()
    assert(result.nonEmpty)
    assert(result.forall(_.getString("c") == "abx"), result.toString)
  }

  private def gradesDeletedCount(sql: String): Long = MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().head.getLong("deletedCount").toLong

  test("delete WHERE resolves the table qualifier") {
    prepareDatabase()
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades WHERE universityGrades.studentId = 1"), 1L)
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades WHERE UNIVERSITYGRADES.studentId = 2"), 1L)
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades WHERE \"universityGrades\".\"studentId\" = 3"), 1L)
    assertEquals(GradeDAO.count().result(), 0L)
  }

  test("delete WHERE resolves the alias and rejects the table name after an alias") {
    prepareDatabase()
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades g WHERE g.studentId = 1"), 1L)
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades g WHERE G.studentId = 2 AND g.classId IN (4, 5)"), 1L)
    val error = intercept[IllegalArgumentException](MongoSqlQueryHolder("DELETE FROM universityGrades g WHERE universityGrades.studentId = 3"))
    assert(error.getMessage.contains("unknown table or alias universityGrades"), error.getMessage)
    assertEquals(GradeDAO.count().result(), 1L)
  }

  test("delete WHERE keeps a nested path and resolves quotes") {
    prepareDatabase()
    TestDatabase.provider.dao("universityGrades").updateOne(Map("studentId" -> 1), Map("$set" -> Map("address" -> Map("city" -> "Old")))).result()
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades WHERE \"address\".\"city\" = 'Old'"), 1L)
    TestDatabase.provider.dao("universityGrades").updateOne(Map("studentId" -> 2), Map("$set" -> Map("address" -> Map("city" -> "Old")))).result()
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades WHERE address.city = 'Old'"), 1L)
  }

  test("delete WHERE rejects an operator in a column") {
    val error = intercept[IllegalArgumentException](MongoSqlQueryHolder("DELETE FROM universityGrades g WHERE g.$x = 1"))
    assert(error.getMessage.contains("not a valid field path"), error.getMessage)
  }

  private def assertDeleteRejected(sql: String, message: String): Unit = {
    val error = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
    assert(error.getMessage.contains(message), error.getMessage)
  }

  test("delete WHERE with a quoted table, OR, NOT and the other forms resolves the qualifier") {
    prepareDatabase()
    assertEquals(gradesDeletedCount("DELETE FROM \"universityGrades\" WHERE universityGrades.studentId = 1"), 1L)
    assertEquals(gradesDeletedCount("DELETE FROM universityGrades g WHERE g.studentId = 2 OR g.studentId = 99"), 1L)
    prepareDatabase()
    assertEquals(
      gradesDeletedCount(
        "DELETE FROM universityGrades g WHERE NOT g.studentId = 1 AND g.studentId NOT IN (1) AND g.classId IS NOT NULL AND g.studentId NOT BETWEEN 5 AND 9"
      ),
      2L
    )
    assertDeleteRejected("DELETE FROM universityGrades g WHERE g.studentId = 1 OR universityGrades.studentId = 2", "unknown table or alias universityGrades")
  }

  test("delete WHERE rejects an empty part and a concatenation on the left side") {
    assertDeleteRejected("DELETE FROM universityGrades WHERE \"\".studentId = 1", "not a valid field path")
    assertDeleteRejected("DELETE FROM universityGrades g WHERE 'a' || 'b' = g.label", "only supported on the right side")
  }

  test("delete WHERE with a schema-qualified column is the column of the table") {
    val dao = TestDatabase.provider.dao("db:delete_schema")
    dao.drop().resultList()
    try {
      List(1, 2, 3).foreach(
        x => dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("x" -> x)).result()
      )
      assertEquals(
        MongoSqlQueryHolder("DELETE FROM db.delete_schema WHERE db.delete_schema.x = 1")
          .run(TestDatabase.provider)
          .resultList()
          .head
          .getLong("deletedCount")
          .toInt,
        1
      )
      // the schema and the table are compared ignoring the case
      assertEquals(
        MongoSqlQueryHolder("DELETE FROM db.delete_schema WHERE DB.Delete_Schema.x = 2")
          .run(TestDatabase.provider)
          .resultList()
          .head
          .getLong("deletedCount")
          .toInt,
        1
      )
      assertEquals(
        MongoSqlQueryHolder("DELETE FROM db.delete_schema WHERE delete_schema.x = 3")
          .run(TestDatabase.provider)
          .resultList()
          .head
          .getLong("deletedCount")
          .toInt,
        1
      )
      assertEquals(dao.count().result(), 0L)
    }
    finally dao.drop().resultList()
  }

  test("delete WHERE with a constant comparison of two literals") {
    prepareDatabase()
    val before = GradeDAO.count().result()
    val none   = MongoSqlQueryHolder("DELETE FROM universityGrades WHERE 2 <> 2").run(TestDatabase.provider).resultList().head
    assertEquals(none.getLong("deletedCount").toInt, 0)
    assertEquals(GradeDAO.count().result(), before)
  }

  test("delete WHERE 1 = 1 deletes every document") {
    val dao = TestDatabase.provider.dao("db:delete_constant")
    dao.drop().resultList()
    try {
      List(1, 2, 3).foreach(
        x => dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("x" -> x)).result()
      )
      val all = MongoSqlQueryHolder("DELETE FROM db.delete_constant WHERE 1 = 1").run(TestDatabase.provider).resultList().head
      assertEquals(all.getLong("deletedCount").toInt, 3)
      assertEquals(dao.count().result(), 0L)
    }
    finally dao.drop().resultList()
  }

  test("delete WHERE rejects a literal on the left side and deletes nothing") {
    prepareDatabase()
    val before = GradeDAO.count().result()
    List("DELETE FROM universityGrades WHERE 'a' IS NULL OR studentId = 1", "DELETE FROM universityGrades WHERE NULL IS NULL").foreach(
      sql => assertDeleteRejected(sql, "the left side of a comparison in WHERE must be a column")
    )
    assertEquals(GradeDAO.count().result(), before)
  }

  test("delete with a JOIN, USING, several tables, LIMIT or ORDER BY is rejected") {
    assertDeleteRejected("DELETE g FROM universityGrades g JOIN other o ON g.id = o.id WHERE g.studentId = 1", "not supported")
    assertDeleteRejected("DELETE FROM universityGrades USING other WHERE universityGrades.studentId = 1", "not supported")
    assertDeleteRejected("DELETE universityGrades, other FROM universityGrades, other WHERE universityGrades.id = other.id", "not supported")
    assertDeleteRejected("DELETE FROM universityGrades WHERE studentId = 1 LIMIT 1", "LIMIT")
    assertDeleteRejected("DELETE FROM universityGrades WHERE studentId = 1 ORDER BY classId", "ORDER BY")
  }

  test("delete WHERE rejects functions and expressions on the left side and deletes nothing") {
    prepareDatabase()
    val before = GradeDAO.count().result()
    List(
      "DELETE FROM universityGrades WHERE lower(label) IS NULL",
      "DELETE FROM universityGrades WHERE lower(label) = 'x'",
      "DELETE FROM universityGrades WHERE studentId + 1 = 2",
      "DELETE FROM universityGrades WHERE CAST(studentId AS VARCHAR) = '1'",
      "DELETE FROM universityGrades WHERE CASE WHEN studentId = 1 THEN 1 ELSE 0 END = 1"
    ).foreach(
      sql => assertDeleteRejected(sql, "in WHERE are not supported")
    )
    assertEquals(GradeDAO.count().result(), before)
  }

  test("delete where a parenthesised column on the left is the column") {
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE (name) IS NULL"), 1L)
    assertEquals(deletedCount("DELETE FROM delete_concat WHERE ((name)) = 'c'"), 1L)
  }

  test("delete where a non-column on the left is rejected") {
    concatCollection()
    List("NULL = name", "[1, 2] = name", "(name, other) = ('a', 'x')", "(SELECT 1) = 1").foreach(
      condition => assertInvalid(s"DELETE FROM delete_concat WHERE $condition", "must be a column")
    )
    intercept[Exception](MongoSqlQueryHolder("DELETE FROM delete_concat WHERE ? = 1"))
    // the parser reads @x = 1 as a user variable expression, which is rejected as an unsupported WHERE expression
    intercept[IllegalArgumentException](MongoSqlQueryHolder("DELETE FROM delete_concat WHERE @x = 1"))
    assertEquals(MongoSqlQueryHolder("SELECT name FROM delete_concat").run(TestDatabase.provider).resultList().size, 5)
  }

  test("delete with NOT BETWEEN keeps the documents on the bounds") {
    val collection = "review_fixes_delete"
    MongoSqlQueryHolder(s"DELETE FROM $collection").run(TestDatabase.provider).resultList()
    List(1, 3, 5, 7, 10).foreach(
      x => MongoSqlQueryHolder(s"INSERT INTO $collection (x) VALUES ($x)").run(TestDatabase.provider).resultList()
    )
    assertEquals(deletedCount(s"DELETE FROM $collection WHERE x NOT BETWEEN 3 AND 7", collection), 2L)
    assertEquals(deletedCount(s"DELETE FROM $collection WHERE x BETWEEN 3 AND 7", collection), 3L)
  }

  private def deletedCount(sql: String, collection: String): Long =
    MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().head.getLong("deletedCount").toLong

  test("H3 a comparison with NULL is rejected, IS NULL is the way to match missing fields") {
    List(
      "DELETE FROM delete_concat WHERE name = NULL",
      "DELETE FROM delete_concat WHERE name <> NULL",
      "DELETE FROM delete_concat WHERE name != NULL",
      "DELETE FROM delete_concat WHERE name IN ('a', NULL)",
      "DELETE FROM delete_concat WHERE name NOT IN ('a', NULL)",
      "UPDATE delete_concat SET x = 1 WHERE name = NULL"
    ).foreach(
      sql => assertInvalid(sql, "IS NULL")
    )
  }

  test("N14 a row of conditions in parentheses is rejected") {
    assertInvalid("DELETE FROM delete_concat WHERE (name = 'a', name = 'b')", "not supported")
  }
}
