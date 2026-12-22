package dev.mongocamp.driver.mongodb.lucene

import dev.mongocamp.driver.mongodb._
import java.util.TimeZone
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause
import org.apache.lucene.search.BooleanQuery
import org.apache.lucene.search.TermQuery
import org.bson.BsonDocument
import org.mongodb.scala.bson.conversions.Bson

class LuceneQueryConverterSuite extends munit.FunSuite {

  private def toJson(query: String, defaultField: String = "default"): String = {
    val bson: Bson = LuceneQueryConverter.toDocument(LuceneQueryConverter.parse(query, defaultField))
    bson.toBsonDocument.toJson
  }

  private def assertQuery(query: String, expectedJson: String, defaultField: String = "default"): Unit = {
    assertEquals(BsonDocument.parse(toJson(query, defaultField)), BsonDocument.parse(expectedJson), query)
  }

  test("values with a leading zero are text, quoted or not") {
    assertQuery("plz:\"01067\"", """{"plz": {"$eq": "01067"}}""")
    assertQuery("-plz:\"01067\"", """{"plz": {"$ne": "01067"}}""")
    assertQuery("-plz:01067", """{"plz": {"$ne": "01067"}}""")
  }

  test("values with a leading zero stay text, plain numbers are converted") {
    assertQuery("plz:01067", """{"plz": {"$eq": "01067"}}""")
    assertQuery("plz:0", """{"plz": {"$eq": 0}}""")
    assertQuery("n:0.5", """{"n": {"$eq": 0.5}}""")
    assertQuery("n:5", """{"n": {"$eq": 5}}""")
  }

  test("email address is one term") {
    assertQuery("email:john.doe@example.com", """{"email": {"$eq": "john.doe@example.com"}}""")
    assertQuery("email:\"john.doe@example.com\"", """{"email": {"$eq": "john.doe@example.com"}}""")
    assertQuery("john.doe@example.com", """{"email": {"$eq": "john.doe@example.com"}}""", "email")
    assertQuery("email:john+tag@example.com", """{"email": {"$eq": "john+tag@example.com"}}""")
    assertQuery("email:john\\+tag@example.com", """{"email": {"$eq": "john+tag@example.com"}}""")
    assertQuery("-email:john.doe@example.com", """{"email": {"$ne": "john.doe@example.com"}}""")
    assertQuery("email:'john.doe@example.com'", """{"email": {"$eq": "john.doe@example.com"}}""")
    assertQuery("email:o'brien@example.com", """{"email": {"$eq": "o'brien@example.com"}}""")
  }

  test("an unquoted term of 300 characters is not split") {
    val value = "a" * 300
    assertQuery("name:" + value, s"""{"name": {"$$eq": "$value"}}""")
  }

  test("wildcard query escapes regex characters") {
    assertQuery("email:*@example.com", """{"email": {"$regex": "^(.*?)@example\\.com\\z", "$options": "is"}}""")
    assertQuery("email:*john+tag@example.com", """{"email": {"$regex": "^(.*?)john\\+tag@example\\.com\\z", "$options": "is"}}""")
    assertQuery("email:john?doe@*.com", """{"email": {"$regex": "^john.doe@(.*?)\\.com\\z", "$options": "is"}}""")
    assertQuery("-email:*@example.com", """{"email": {"$not": {"$regex": "^(.*?)@example\\.com\\z", "$options": "is"}}}""")
  }

  test("wildcard query has to match the whole value") {
    assertQuery("name:John*", """{"$and": [{"name": {"$regex": "^John(.*?)\\z", "$options": "is"}}]}""")
    assertQuery("name:*Dowe", """{"name": {"$regex": "^(.*?)Dowe\\z", "$options": "is"}}""")
    assertQuery("name:*John*", """{"name": {"$regex": "^(.*?)John(.*?)\\z", "$options": "is"}}""")
    assertQuery("name:\"John Dowe*\"", """{"name": {"$regex": "^John Dowe(.*?)\\z", "$options": "is"}}""")
    assertQuery("name:\"*John Dowe\"", """{"name": {"$regex": "^(.*?)John Dowe\\z", "$options": "is"}}""")
    assertQuery("name:\"*John Dowe*\"", """{"name": {"$regex": "^(.*?)John Dowe(.*?)\\z", "$options": "is"}}""")
    assertQuery("name:J?hn", """{"name": {"$regex": "^J.hn\\z", "$options": "is"}}""")
  }

  test("prefix query escapes regex characters") {
    assertQuery("email:john.doe@*", """{"$and": [{"email": {"$regex": "^john\\.doe@(.*?)\\z", "$options": "is"}}]}""")
    assertQuery("email:john+tag*", """{"$and": [{"email": {"$regex": "^john\\+tag(.*?)\\z", "$options": "is"}}]}""")
    assertQuery("version:1.2*", """{"$and": [{"version": {"$regex": "^1\\.2(.*?)\\z", "$options": "is"}}]}""")
  }

  test("quoted value is searched as exact value") {
    assertQuery("name:\"Hallo Welt\"", """{"name": {"$eq": "Hallo Welt"}}""")
    assertQuery("\"Hallo Welt\"", """{"name": {"$eq": "Hallo Welt"}}""", "name")
    assertQuery("name:\"Hallo  Welt \"", """{"name": {"$eq": "Hallo  Welt "}}""")
    assertQuery("name:\"Hallo \\\"Welt\\\"\"", """{"name": {"$eq": "Hallo \"Welt\""}}""")
    assertQuery("name:\"a.b c+d (e)\"", """{"name": {"$eq": "a.b c+d (e)"}}""")
    assertQuery("name:\"'Hallo Welt'\"", """{"name": {"$eq": "'Hallo Welt'"}}""")
    assertQuery("name:\"Hallo Welt\"~2", """{"name": {"$eq": "Hallo Welt"}}""")
    assertQuery("-name:\"Hallo Welt\"", """{"name": {"$ne": "Hallo Welt"}}""")
    assertQuery("name:(\"Hallo Welt\" OR \"Hello World\")", """{"$or": [{"name": {"$eq": "Hallo Welt"}}, {"name": {"$eq": "Hello World"}}]}""")
  }

  test("phrase query of other parsers is searched as exact value") {
    val phraseQuery = new org.apache.lucene.queryparser.classic.QueryParser("name", new MongoCampLuceneAnalyzer()).parse("name:\"Hallo  Welt\"")
    assert(phraseQuery.isInstanceOf[org.apache.lucene.search.PhraseQuery], phraseQuery.getClass.getName)
    val bson: Bson = LuceneQueryConverter.toDocument(phraseQuery)
    assertEquals(bson.toBsonDocument, BsonDocument.parse("""{"name": {"$eq": "Hallo Welt"}}"""))
  }

  test("quoted value with wildcard is a wildcard query") {
    assertQuery("name:\"Wie geht's?\"", """{"name": {"$eq": "Wie geht's?"}}""")
    assertQuery("name:\"Latasha *millan\"", """{"name": {"$regex": "^Latasha (.*?)millan\\z", "$options": "is"}}""")
    assertQuery("name:\"a.b *\"", """{"name": {"$regex": "^a\\.b (.*?)\\z", "$options": "is"}}""")
    assertQuery("name:\"Latasha*millan\"", """{"name": {"$regex": "^Latasha(.*?)millan\\z", "$options": "is"}}""")
    assertQuery("-name:\"Latasha*millan\"", """{"name": {"$not": {"$regex": "^Latasha(.*?)millan\\z", "$options": "is"}}}""")
  }

  test("date with time zone offset keeps the offset") {
    val expected = """{"registered": {"$eq": {"$date": "2014-04-19T20:44:27Z"}}}"""
    assertQuery("registered:20140419T224427000\\+0200", expected)
    assertQuery("registered:20140419T224427\\+0200", expected)
    assertQuery("registered:\"2014-04-19T22:44:27+02:00\"", expected)
    assertQuery("registered:2014-04-19T22\\:44\\:27.000+02\\:00", expected)
  }

  private def withDefaultTimeZone[T](timeZoneId: String)(body: => T): T = {
    val defaultTimeZone = TimeZone.getDefault
    try {
      TimeZone.setDefault(TimeZone.getTimeZone(timeZoneId))
      body
    }
    finally TimeZone.setDefault(defaultTimeZone)
  }

  test("date with Z is UTC") {
    withDefaultTimeZone("Europe/Berlin") {
      val expected = """{"registered": {"$eq": {"$date": "2014-04-19T22:44:27Z"}}}"""
      assertQuery("registered:20140419T224427000Z", expected)
      assertQuery("registered:20140419T224427Z", expected)
      assertQuery("registered:2014-04-19T22\\:44\\:27Z", expected)
      assertQuery("registered:20140419T2244Z", """{"registered": {"$eq": {"$date": "2014-04-19T22:44:00Z"}}}""")
    }
  }

  test("date without time zone offset uses the default time zone of the JVM") {
    withDefaultTimeZone("UTC") {
      val expected = """{"registered": {"$eq": {"$date": "2014-04-19T22:44:27Z"}}}"""
      assertQuery("registered:20140419T224427000", expected)
      assertQuery("registered:20140419T224427", expected)
      assertQuery("registered:2014-04-19T22\\:44\\:27", expected)
      assertQuery("registered:20140419T2244", """{"registered": {"$eq": {"$date": "2014-04-19T22:44:00Z"}}}""")
      assertQuery("registered:2014-04-19", """{"registered": {"$eq": {"$date": "2014-04-19T00:00:00Z"}}}""")
    }
    withDefaultTimeZone("Europe/Berlin") {
      val expected = """{"registered": {"$eq": {"$date": "2014-04-19T20:44:27Z"}}}"""
      assertQuery("registered:20140419T224427000", expected)
      assertQuery("registered:20140419T224427", expected)
      assertQuery("registered:2014-04-19T22\\:44\\:27", expected)
      assertQuery("registered:2014-04-19", """{"registered": {"$eq": {"$date": "2014-04-18T22:00:00Z"}}}""")
      // a time zone offset is stronger than the default time zone
      assertQuery("registered:20140419T224427000\\+0200", expected)
      assertQuery("registered:\"2014-04-19T22:44:27+02:00\"", expected)
    }
  }

  test("date range respects time zone offset") {
    assertQuery(
      "registered:[2014-04-20T00\\:00\\:00+02\\:00 TO 2014-04-22T23\\:59\\:59+02\\:00]",
      """{"registered": {"$lte": {"$date": "2014-04-22T21:59:59Z"}, "$gte": {"$date": "2014-04-19T22:00:00Z"}}}"""
    )
  }

  test("date parsing is strict") {
    assertQuery("code:20140419T224427000X", """{"code": {"$eq": "20140419T224427000X"}}""")
    assertQuery("code:20140419T22442", """{"code": {"$eq": "20140419T22442"}}""")
    assertQuery("code:20141319T224427", """{"code": {"$eq": "20141319T224427"}}""")
  }

  test("field names starting with $ are rejected") {
    intercept[IllegalArgumentException](toJson("$comment:x", "name"))
    intercept[IllegalArgumentException](toJson("-$comment:x", "name"))
    intercept[IllegalArgumentException](toJson("x", "$where"))
  }

  test("operator-like field in range/prefix/wildcard/phrase queries is rejected") {
    intercept[IllegalArgumentException](toJson("$where:a*"))
    intercept[IllegalArgumentException](toJson("$where:*a"))
    intercept[IllegalArgumentException](toJson("-$where:a*"))
    intercept[IllegalArgumentException](toJson("$expr:[1 TO 2]"))
    intercept[IllegalArgumentException](toJson("-$expr:[1 TO 2]"))
    intercept[IllegalArgumentException](toJson("$x:\"a b\""))
  }

  test("a dollar sign in a dotted path segment is rejected") {
    intercept[IllegalArgumentException](toJson("a.$where:x"))
    intercept[IllegalArgumentException](toJson("$a.b:x"))
    intercept[IllegalArgumentException](toJson("a.$expr:[1 TO 2]"))
  }

  test("operator-like field in fuzzy, regexp and boosted queries is rejected") {
    intercept[IllegalArgumentException](toJson("$where:x~"))
    intercept[IllegalArgumentException](toJson("$where:/x/"))
    intercept[IllegalArgumentException](toJson("$where:x^2"))
  }

  test("a FILTER clause is converted like a MUST clause") {
    def convert(occur: BooleanClause.Occur): org.bson.BsonDocument = {
      val query = new BooleanQuery.Builder()
        .add(new TermQuery(new Term("a", "x")), occur)
        .add(new TermQuery(new Term("b", "y")), BooleanClause.Occur.MUST)
        .build()
      val bson: Bson = LuceneQueryConverter.toDocument(query)
      bson.toBsonDocument
    }
    assertEquals(convert(BooleanClause.Occur.FILTER), convert(BooleanClause.Occur.MUST))
  }

  test("boosted queries are converted like the wrapped query") {
    assertQuery("name:John^2", """{"name": {"$eq": "John"}}""")
    assertQuery("(name:John name:Jane)^2", """{"$or": [{"name": {"$eq": "John"}}, {"name": {"$eq": "Jane"}}]}""")
    assertQuery("+name:John +(age:5 age:6)^3", """{"$and": [{"name": {"$eq": "John"}}, {"$or": [{"age": {"$eq": 5}}, {"age": {"$eq": 6}}]}]}""")
  }

  test("query types without a conversion are rejected instead of matching everything") {
    val fuzzy = intercept[IllegalArgumentException](toJson("name:John~"))
    assert(fuzzy.getMessage.contains("FuzzyQuery"), fuzzy.getMessage)
    val regexp = intercept[IllegalArgumentException](toJson("name:/jo.n/"))
    assert(regexp.getMessage.contains("RegexpQuery"), regexp.getMessage)
    val boosted = intercept[IllegalArgumentException](toJson("name:John~^2"))
    assert(boosted.getMessage.contains("FuzzyQuery"), boosted.getMessage)
    intercept[IllegalArgumentException](toJson("name:x AND name:y~"))
  }

  test("match all query is converted to an empty filter") {
    assertQuery("*:*", "{}")
  }

  test("invalid field name message uses the same format as the Filter validation") {
    val lucene = intercept[IllegalArgumentException](toJson("$where:x"))
    assert(lucene.getMessage.startsWith("Invalid field name: '$where'"), lucene.getMessage)
    val filter = intercept[IllegalArgumentException](Filter.validateFieldName("$where"))
    assertEquals(filter.getMessage, "Invalid field name: '$where'")
  }

  test("empty field names and empty path segments are rejected") {
    intercept[IllegalArgumentException](toJson("x", ""))
    intercept[IllegalArgumentException](toJson("a..b:x"))
    intercept[IllegalArgumentException](toJson("a.:x"))
  }

  test("dotted field names are still accepted") {
    assertQuery("address.city:Berlin", """{"address.city": {"$eq": "Berlin"}}""")
  }

  test("non numeric values fall back to string") {
    assertQuery("name:abc", """{"name": {"$eq": "abc"}}""")
  }

  test("open ranges") {
    assertQuery("n:[5 TO *]", """{"n": {"$gte": 5}}""")
    assertQuery("n:[* TO 5]", """{"n": {"$lte": 5}}""")
    assertQuery("n:{5 TO *]", """{"n": {"$gt": 5}}""")
    assertQuery("n:[* TO 5}", """{"n": {"$lt": 5}}""")
    assertQuery("n:[5 TO 50]", """{"n": {"$gte": 5, "$lte": 50}}""")
    assertQuery("n:{5 TO 50}", """{"n": {"$gt": 5, "$lt": 50}}""")
    assertQuery("-n:[5 TO *]", """{"n": {"$not": {"$gte": 5}}}""")
    assertQuery("d:[2018-01-01T00:00:00Z TO *]", """{"d": {"$gte": {"$date": "2018-01-01T00:00:00Z"}}}""")
    assertQuery("d:[* TO 2018-01-01T00:00:00Z]", """{"d": {"$lte": {"$date": "2018-01-01T00:00:00Z"}}}""")
    assertQuery("n:[* TO *]", """{"n": {"$exists": true}}""")
  }

  test("comparison operators") {
    assertQuery("n:>=5", """{"n": {"$gte": 5}}""")
    assertQuery("n:>5", """{"n": {"$gt": 5}}""")
    assertQuery("n:<=5", """{"n": {"$lte": 5}}""")
    assertQuery("n:<5", """{"n": {"$lt": 5}}""")
    assertQuery("n:>=2.5", """{"n": {"$gte": 2.5}}""")
    assertQuery("-n:>=5", """{"n": {"$not": {"$gte": 5}}}""")
    assertQuery("n:>=5 AND n:<10", """{"$and": [{"n": {"$gte": 5}}, {"n": {"$lt": 10}}]}""")
    assertQuery("d:>=2018-01-01T00\\:00\\:00Z", """{"d": {"$gte": {"$date": "2018-01-01T00:00:00Z"}}}""")
    // quoted values are exact values
    assertQuery("n:\">=5\"", """{"n": {"$eq": ">=5"}}""")
  }

  test("exists") {
    assertQuery("_exists_:opt", """{"opt": {"$exists": true}}""")
    assertQuery("-_exists_:opt", """{"opt": {"$exists": false}}""")
    assertQuery("NOT _exists_:opt", """{"opt": {"$exists": false}}""")
    assertQuery("_exists_:opt AND a:b", """{"$and": [{"opt": {"$exists": true}}, {"a": {"$eq": "b"}}]}""")
    assertQuery("n:*", """{"n": {"$exists": true}}""")
    assertQuery("_id:*", """{"_id": {"$exists": true}}""")
    assertQuery("name:*", """{"name": {"$exists": true}}""")
    assertQuery("-n:*", """{"n": {"$exists": false}}""")
  }

  test("operator-like field in exists queries is rejected") {
    intercept[IllegalArgumentException](toJson("_exists_:$where"))
    intercept[IllegalArgumentException](toJson("$where:*"))
    intercept[IllegalArgumentException](toJson("a.$expr:[* TO *]"))
  }

  test("unsupported queries throw IllegalArgumentException") {
    List("name:foo~", "name:foo~^2").foreach(
      query => intercept[IllegalArgumentException](toJson(query))
    )
  }

  // ---- review 4.0.0: ReDoS protection of wildcard terms ----

  private def regexOf(query: String): String = {
    val value = BsonDocument.parse(toJson(query)).get("name")
    if (value.isRegularExpression) value.asRegularExpression().getPattern else value.asDocument().get("$regex").asString().getValue
  }

  test("consecutive wildcards collapse to one") {
    val regex = regexOf("name:a**b")
    assertEquals(regex.sliding(2).count(_ == ".*"), 1, regex)
    assert(!regex.contains("**"), regex)
  }

  test("a term with more than 10 wildcards is rejected with an IllegalArgumentException") {
    val error = intercept[IllegalArgumentException](toJson("name:" + List.fill(11)("a").mkString("*") + "*"))
    assert(error.getMessage != null && error.getMessage.nonEmpty)
    // 10 wildcards are still fine
    toJson("name:" + List.fill(10)("a").mkString("*"))
  }

  test("a term longer than 1000 characters is rejected with an IllegalArgumentException") {
    intercept[IllegalArgumentException](toJson("name:*" + "a" * 1001 + "*"))
  }

  test("a normal wildcard term still converts and matches") {
    val regex = regexOf("name:*abc*")
    assert(java.util.regex.Pattern.compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL).matcher("xxABCyy").find())
    assert(!java.util.regex.Pattern.compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL).matcher("xxabyy").find())
  }

  // characterization of the value type inference, independent of the default time zone of the JVM
  private def convertedDoc(query: String, searchWithValueAndString: Boolean = false): BsonDocument =
    LuceneQueryConverter.toDocument(LuceneQueryConverter.parse(query, "default"), searchWithValueAndString).toBsonDocument

  private def eqValue(doc: BsonDocument, field: String): org.bson.BsonValue = doc.getDocument(field).get("$eq")

  private def yearAndMonthInDefaultZone(value: org.bson.BsonValue): (Int, Int) = {
    val zoned = java.time.Instant.ofEpochMilli(value.asDateTime().getValue).atZone(java.time.ZoneId.of(TimeZone.getDefault.getID))
    (zoned.getYear, zoned.getMonthValue)
  }

  test("a value with leading zeros is text") {
    assertEquals(eqValue(convertedDoc("zip:01234"), "zip"), new org.bson.BsonString("01234"))
  }

  test("a quoted value is inferred like an unquoted value") {
    assertEquals(eqValue(convertedDoc("zip:\"01234\""), "zip"), new org.bson.BsonString("01234"))
    assert(eqValue(convertedDoc("age:\"25\""), "age").isNumber)
    assert(eqValue(convertedDoc("age:25"), "age").isNumber)
  }

  test("true is inferred as boolean") {
    assertEquals(eqValue(convertedDoc("flag:true"), "flag"), new org.bson.BsonBoolean(true))
    assertEquals(eqValue(convertedDoc("flag:false"), "flag"), new org.bson.BsonBoolean(false))
  }

  test("a number is inferred as number") {
    assert(eqValue(convertedDoc("n:42"), "n").isNumber)
    assertEquals(eqValue(convertedDoc("n:1.5"), "n").asDouble().getValue, 1.5)
  }

  test("a bare year is inferred as number, not as date") {
    val value = eqValue(convertedDoc("y:2020"), "y")
    assert(!value.isDateTime, value.toString)
    assert(value.isInt64, value.toString)
    assertEquals(value.asInt64().getValue, 2020L)
  }

  test("a year and month is inferred as date in the default time zone") {
    val value = eqValue(convertedDoc("v:2020-01"), "v")
    assert(value.isDateTime, value.toString)
    assertEquals(yearAndMonthInDefaultZone(value), (2020, 1))
  }

  test("searchWithValueAndString searches the inferred value and the string") {
    val doc = convertedDoc("zip:2020-01", searchWithValueAndString = true)
    val or  = doc.getArray("$or")
    assertEquals(or.size(), 2)
    val first  = or.get(0).asDocument().getDocument("zip").get("$eq")
    val second = or.get(1).asDocument().getDocument("zip").get("$eq")
    assert(first.isDateTime, first.toString)
    assertEquals(second, new org.bson.BsonString("2020-01"))
  }

  test("searchWithValueAndString adds no alternative for a plain string") {
    assertEquals(convertedDoc("name:abc", searchWithValueAndString = true), BsonDocument.parse("""{"name": {"$eq": "abc"}}"""))
  }

}
