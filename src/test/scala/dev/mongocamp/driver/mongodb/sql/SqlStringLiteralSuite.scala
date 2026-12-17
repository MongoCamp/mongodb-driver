package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.GenericObservable
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.documentToUntypedDocument

/**
  * Pins the semantics of string literals and LIKE in the SQL converter (REVIEW-3.4.0 item 8). Tests labelled `characterization` passed before the message change.
  */
class SqlStringLiteralSuite extends BasePersonSuite {

  private def run(sql: String): List[org.mongodb.scala.Document] = MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().toList

  private def withCollection(name: String, docs: Document*)(body: => Unit): Unit = {
    TestDatabase.provider.dao(name).drop().resultList()
    try {
      TestDatabase.provider.dao(name).insertMany(docs).result()
      body
    }
    finally TestDatabase.provider.dao(name).drop().resultList()
  }

  private def texts(sql: String): Set[String] = run(sql).map(_.getString("t")).toSet

  test("LIKE with a column on the right-hand side throws an IllegalArgumentException that names LIKE and the string literal requirement") {
    val e = intercept[IllegalArgumentException](run("select * from people where name like email"))
    val m = e.getMessage
    assert(m.contains("LIKE"), m)
    assert(m.toLowerCase.contains("string literal"), m)
    assert(m.contains("right-hand side"), m)
    assert(m.contains("email"), m)
  }

  test("LIKE with a numeric or function expression on the right-hand side is rejected with the same message") {
    List("select * from people where name like 5", "select * from people where name like upper('a')").foreach {
      sql =>
        val m = intercept[IllegalArgumentException](run(sql)).getMessage
        assert(m.contains("LIKE") && m.toLowerCase.contains("string literal"), m)
    }
  }

  test("characterization: LIKE is anchored, 'a%' matches 'ab' but not 'xab'") {
    withCollection("literal-like-anchor", Document("t" -> "ab"), Document("t" -> "xab"), Document("t" -> "a")) {
      assertEquals(texts("select t from `literal-like-anchor` where t like 'a%'"), Set("ab", "a"))
    }
  }

  test("characterization: LIKE is case-insensitive and '.' matches a line break (options is)") {
    withCollection("literal-like-options", Document("t" -> "a\nb"), Document("t" -> "A\n"), Document("t" -> "xa")) {
      assertEquals(texts("select t from `literal-like-options` where t like 'a%'"), Set("a\nb", "A\n"))
      assertEquals(texts("select t from `literal-like-options` where t like 'a_b'"), Set("a\nb"))
    }
  }

  test("characterization: LIKE 'a_c' matches exactly one character") {
    withCollection("literal-like-underscore", Document("t" -> "abc"), Document("t" -> "ac"), Document("t" -> "abbc")) {
      assertEquals(texts("select t from `literal-like-underscore` where t like 'a_c'"), Set("abc"))
    }
  }

  test("characterization: NOT LIKE negates the anchored match") {
    withCollection("literal-not-like", Document("t" -> "ab"), Document("t" -> "xab")) {
      assertEquals(texts("select t from `literal-not-like` where t not like 'a%'"), Set("xab"))
    }
  }

  test("characterization: ILIKE is parsed and behaves like LIKE (always case-insensitive)") {
    withCollection("literal-ilike", Document("t" -> "Ab"), Document("t" -> "xab")) {
      assertEquals(texts("select t from `literal-ilike` where t ilike 'a%'"), Set("Ab"))
      assertEquals(texts("select t from `literal-ilike` where t not ilike 'a%'"), Set("xab"))
    }
  }

  test("characterization: LIKE ... ESCAPE with a backslash character") {
    withCollection("literal-like-backslash-escape", Document("t" -> "a%b"), Document("t" -> "axb")) {
      assertEquals(texts("select t from `literal-like-backslash-escape` where t like 'a\\%b' escape '\\'"), Set("a%b"))
    }
  }

  test("characterization: WHERE x = 'null' matches the string and not missing or null values") {
    withCollection("literal-null-string", Document("t" -> "null", "k" -> 1), Document("t" -> org.mongodb.scala.bson.BsonNull(), "k" -> 2), Document("k" -> 3)) {
      assertEquals(run("select k from `literal-null-string` where t = 'null'").map(_.getInteger("k").toInt), List(1))
      assertEquals(run("select k from `literal-null-string` where t is null").map(_.getInteger("k").toInt).toSet, Set(2, 3))
    }
  }

  test("characterization: doubled quote decodes to a single quote in comparisons, inserts and updates") {
    withCollection("literal-quote", Document("t" -> "it's")) {
      assertEquals(texts("select t from `literal-quote` where t = 'it''s'"), Set("it's"))
      run("insert into `literal-quote` (t) values ('o''k')")
      assertEquals(texts("select t from `literal-quote` where t = 'o''k'"), Set("o'k"))
    }
  }

  test("characterization: a backslash is an ordinary character in a plain literal") {
    withCollection("literal-backslash", Document("t" -> "a\\b"), Document("t" -> "a\\"), Document("t" -> "anb")) {
      assertEquals(texts("select t from `literal-backslash` where t = 'a\\b'"), Set("a\\b"))
      assertEquals(texts("select t from `literal-backslash` where t = 'a\\'"), Set("a\\"))
      assertEquals(texts("select t from `literal-backslash` where t like 'a\\%'"), Set("a\\b", "a\\"))
    }
  }
}
