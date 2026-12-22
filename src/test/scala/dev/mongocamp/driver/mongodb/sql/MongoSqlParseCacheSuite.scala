package dev.mongocamp.driver.mongodb.sql

import java.sql.SQLException
import net.sf.jsqlparser.expression.LongValue
import net.sf.jsqlparser.statement.select.Limit
import net.sf.jsqlparser.statement.select.PlainSelect

/** Parse cache of `MongoSqlQueryHolder`. `parseCount` and the cache are global, so every test uses SQL texts of its own and asserts deltas. The cache seams
  * (`withParseCache`, `parseCacheEstimatedSize`) keep the tests independent of the configured size. "RED" tests fail until the cache exists, "characterization"
  * tests pass already and must stay green.
  */
class MongoSqlParseCacheSuite extends munit.FunSuite {

  // the string values of a BSON tree (toJson escapes characters outside the BMP, so compare values, not JSON text)
  private def stringValues(value: org.bson.BsonValue): List[String] = {
    if (value.isString) List(value.asString().getValue)
    else if (value.isDocument)
      value
        .asDocument()
        .values()
        .toArray
        .toList
        .flatMap(
          v => stringValues(v.asInstanceOf[org.bson.BsonValue])
        )
    else if (value.isArray)
      value
        .asArray()
        .getValues
        .toArray
        .toList
        .flatMap(
          v => stringValues(v.asInstanceOf[org.bson.BsonValue])
        )
    else Nil
  }

  private def pipelineText(holder: MongoSqlQueryHolder): String = holder.getAggregatePipeline.map(_.toJson()).mkString("[", ",", "]")

  test("RED: the same SQL text through MongoSqlQueryHolder(sql) 100 times is parsed once") {
    val sql    = "SELECT name, age FROM parse_cache_same WHERE age > 4711"
    val before = MongoSqlQueryHolder.parseCount.get()
    MongoSqlQueryHolder.withParseCache(256) {
      (1 to 100).foreach(
        _ => MongoSqlQueryHolder(sql)
      )
    }
    assertEquals(MongoSqlQueryHolder.parseCount.get() - before, 1L)
  }

  test("RED: 300 distinct statements keep the estimated cache size at 256 or below (and the cache is used)") {
    MongoSqlQueryHolder.withParseCache(256) {
      (1 to 300).foreach(
        i => MongoSqlQueryHolder(s"SELECT a FROM parse_cache_size WHERE b = $i")
      )
      val size = MongoSqlQueryHolder.parseCacheEstimatedSize
      assert(size > 0L, s"the cache holds nothing, size $size")
      assert(size <= 256L, s"the cache holds $size entries")
    }
  }

  test("characterization: withParseCache(0) parses every time") {
    val sql    = "SELECT a FROM parse_cache_zero WHERE b = 1"
    val before = MongoSqlQueryHolder.parseCount.get()
    MongoSqlQueryHolder.withParseCache(0) {
      (1 to 5).foreach(
        _ => MongoSqlQueryHolder(sql)
      )
    }
    assertEquals(MongoSqlQueryHolder.parseCount.get() - before, 5L)
  }

  test("characterization: a parse error is not cached, every attempt parses again and throws") {
    val sql    = "SELEC a FRM parse_cache_error"
    val before = MongoSqlQueryHolder.parseCount.get()
    MongoSqlQueryHolder.withParseCache(256) {
      (1 to 3).foreach(
        _ => intercept[SQLException](MongoSqlQueryHolder(sql))
      )
    }
    assertEquals(MongoSqlQueryHolder.parseCount.get() - before, 3L)
  }

  test("characterization: a cached statement gives the same pipeline on two holders and one holder does not influence the other") {
    val sql = "SELECT name, count(*) AS c FROM parse_cache_shared WHERE age > 10 GROUP BY name ORDER BY name LIMIT 5"
    MongoSqlQueryHolder.withParseCache(256) {
      val first    = MongoSqlQueryHolder(sql)
      val expected = pipelineText(first)
      // use the first holder in several ways before the second one is built
      first.getAggregatePipeline(true)
      first.getAggregatePipeline(false)
      val second = MongoSqlQueryHolder(sql)
      assertEquals(pipelineText(second), expected)
      assertEquals(pipelineText(first), expected)
      assertEquals(second.getCollection, "parse_cache_shared")
    }
  }

  test("characterization: a corpus of 30 statements gives identical pipelines cached and fresh") {
    val corpus = (1 to 30).map {
      i =>
        i % 5 match {
          case 0 => s"SELECT name FROM parse_cache_corpus$i WHERE age = $i"
          case 1 => s"SELECT name, age FROM parse_cache_corpus$i WHERE age > $i AND name LIKE 'a%' ORDER BY age DESC LIMIT $i"
          case 2 => s"SELECT age, count(*) AS c FROM parse_cache_corpus$i GROUP BY age HAVING count(*) > $i"
          case 3 => s"SELECT p.name FROM parse_cache_corpus$i p WHERE p.age IN ($i, ${i + 1}, ${i + 2})"
          case _ => s"SELECT DISTINCT name FROM parse_cache_corpus$i WHERE age BETWEEN $i AND ${i + 10} LIMIT 3 OFFSET 1"
        }
    }
    val fresh = MongoSqlQueryHolder.withParseCache(0)(
      corpus.map(
        sql => pipelineText(MongoSqlQueryHolder(sql))
      )
    )
    val cached = MongoSqlQueryHolder.withParseCache(256) {
      // twice: the second round is served from the cache
      corpus.foreach(
        sql => MongoSqlQueryHolder(sql)
      )
      corpus.map(
        sql => pipelineText(MongoSqlQueryHolder(sql))
      )
    }
    assertEquals(cached, fresh)
  }

  test("characterization: non-ASCII text survives the parse path") {
    val sql = "SELECT name FROM parse_cache_unicode WHERE city = 'Zürich 😀'"
    List(0L, 256L).foreach {
      size =>
        val stages = MongoSqlQueryHolder.withParseCache(size)(MongoSqlQueryHolder(sql).getAggregatePipeline.map(_.toBsonDocument))
        assert(
          stages.exists(
            stage => stringValues(stage).contains("Zürich 😀")
          ),
          s"cache size $size: $stages"
        )
    }
  }

  test("RED: the public stringToStatement returns a fresh statement, mutating it does not change later holders") {
    val sql = "SELECT name FROM parse_cache_fresh WHERE age > 31"
    MongoSqlQueryHolder.withParseCache(256) {
      val baseline = MongoSqlQueryHolder.withParseCache(0)(pipelineText(MongoSqlQueryHolder(sql)))
      val first    = MongoSqlQueryHolder.stringToStatement(sql)
      val second   = MongoSqlQueryHolder.stringToStatement(sql)
      assert(!(first eq second), "two calls returned the same instance")
      first match {
        case select: PlainSelect => select.setLimit(new Limit().withRowCount(new LongValue(1)))
        case other               => fail(s"unexpected statement $other")
      }
      assertEquals(pipelineText(MongoSqlQueryHolder(sql)), baseline)
    }
  }

  test("RED: a text longer than 16 KB is not cached") {
    val sql = "SELECT name FROM parse_cache_long WHERE note = '" + ("x" * 20000) + "'"
    MongoSqlQueryHolder.withParseCache(256) {
      val sizeBefore  = MongoSqlQueryHolder.parseCacheEstimatedSize
      val countBefore = MongoSqlQueryHolder.parseCount.get()
      MongoSqlQueryHolder(sql)
      MongoSqlQueryHolder(sql)
      assertEquals(MongoSqlQueryHolder.parseCount.get() - countBefore, 2L)
      assertEquals(MongoSqlQueryHolder.parseCacheEstimatedSize, sizeBefore)
    }
  }
}
