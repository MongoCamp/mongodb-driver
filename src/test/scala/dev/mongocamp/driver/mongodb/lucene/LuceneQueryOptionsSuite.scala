package dev.mongocamp.driver.mongodb.lucene

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.util.Date
import java.util.TimeZone
import org.bson.types.ObjectId
import org.bson.BsonDocument
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.Document

class LuceneQueryOptionsSuite extends munit.FunSuite {

  private object OptionsDAO extends MongoDAO[Document](TestDatabase.provider, "lucene-options")

  private val utc      = TimeZone.getTimeZone("UTC")
  private val defaults = LuceneQueryOptions(timeZone = utc)

  private val hexId = "6ad7c1f77bcf86cd79943901"

  private def json(query: String, options: LuceneQueryOptions): BsonDocument =
    LuceneQueryConverter.toDocument(LuceneQueryConverter.parse(query, "default"), options).toBsonDocument

  private def assertQuery(query: String, options: LuceneQueryOptions, expectedJson: String): Unit =
    assertEquals(BsonDocument.parse(json(query, options).toJson), BsonDocument.parse(expectedJson), query)

  private def keys(query: String, options: LuceneQueryOptions): Set[String] =
    OptionsDAO.find(json(query, options)).resultList().map(_.getString("key")).toSet

  override def beforeAll(): Unit = {
    OptionsDAO.drop().result()
    OptionsDAO
      .insertMany(
        List(
          Document("key" -> "bob", "name"      -> "bob", "n"   -> 10),
          Document("key" -> "Bob", "name"      -> "Bob", "n"   -> 123L),
          Document("key" -> "lines", "name"    -> "Bo\nb", "n" -> 2.5),
          Document("key" -> "numberText", "n"  -> "1a"),
          Document("key" -> "other", "n"       -> 20, "at"     -> new Date(1718452800000L)), // 2024-06-15T12:00:00Z
          Document("key" -> "midnight", "at"   -> new Date(1718409600000L)), // 2024-06-15T00:00:00Z
          Document("key" -> "nextDay", "at"    -> new Date(1718496000000L)), // 2024-06-16T00:00:00Z
          Document("key" -> "dateText", "note" -> "2024-06-15T12:00:00Z"),
          Document("key" -> "star", "note"     -> "a*c"),
          Document("key" -> "noStar", "note"   -> "abc"),
          Document("key" -> "objectId", "_id"  -> new ObjectId(hexId)),
          Document("key" -> "textId", "_id"    -> "6ad7-text")
        )
      )
      .result()
  }

  override def afterAll(): Unit = OptionsDAO.drop().result()

  test("the defaults convert like without options") {
    List("name:Jo*", "name:J?n", "n:1*", "_id:6ad7*", "note:\"a*c\"", "note:\"12\"", "d:2014-04", "d:[* TO 2024-06-15]", "a AND b OR -c").foreach(
      query => {
        val parsed = LuceneQueryConverter.parse(query, "default")
        assertEquals(
          LuceneQueryConverter.toDocument(parsed, LuceneQueryOptions()).toBsonDocument,
          LuceneQueryConverter.toDocument(parsed).toBsonDocument,
          query
        )
      }
    )
  }

  test("caseSensitive: wildcards and prefixes match the case") {
    val options = defaults.copy(caseSensitive = true)
    assertEquals(keys("name:B*", defaults), Set("bob", "Bob", "lines"))
    assertEquals(keys("name:B*", options), Set("Bob", "lines"))
    assertEquals(keys("name:?ob", options), Set("bob", "Bob"))
    assertEquals(keys("name:*B", options), Set.empty[String])
    assertEquals(keys("name:* AND -name:B*", options), Set("bob"))
    assertQuery("name:J*n", options, """{"name": {"$regex": "^J(.*?)n\\z", "$options": "s"}}""")
  }

  test("caseSensitive: a prefix uses the bounds of an index") {
    assertQuery("name:Bo*", defaults.copy(caseSensitive = true), """{"$and": [{"name": {"$regex": "^Bo", "$options": "s"}}]}""")
    OptionsDAO.createIndexForField("name").result()
    val find    = Document("find" -> "lucene-options", "filter" -> json("name:Bo*", defaults.copy(caseSensitive = true)), "hint" -> Document("name" -> 1))
    val explain = TestDatabase.provider.database().runCommand(Document("explain" -> find, "verbosity" -> "queryPlanner")).result()
    assert(explain.toJson().contains("""[\"Bo\", \"Bp\")"""), explain.toJson())
  }

  test("numberWildcards: a pattern of number characters matches numbers too") {
    val options = defaults.copy(numberWildcards = true)
    assertEquals(keys("n:1*", defaults), Set("numberText"))
    assertEquals(keys("n:1*", options), Set("bob", "Bob", "numberText"))
    assertEquals(keys("n:2?", options), Set("other"))
    assertEquals(keys("n:*.5", options), Set("lines"))
    assertEquals(keys("n:* AND -n:1*", options), Set("lines", "other"))
    // other characters cannot be in a number, the filter stays a plain regular expression
    assertEquals(json("n:1a*", options), json("n:1a*", defaults))
    assertEquals(json("n:\\-*", options), json("n:\\-*", defaults))
  }

  test("objectIdWildcards: a hex pattern on _id matches ObjectIds and texts") {
    val options = defaults.copy(objectIdWildcards = true)
    assertEquals(keys("_id:6ad7*", defaults), Set("textId"))
    assertEquals(keys("_id:6ad7*", options), Set("objectId", "textId"))
    assertEquals(keys("_id:6AD7C*", options), Set("objectId"))
    assertEquals(keys("_id:*c1f77b*", options), Set("objectId"))
    assertEquals(keys("key:(objectId OR textId) AND -_id:6ad7c*", options), Set("textId"))
    assertEquals(json("_id:xyz*", options), json("_id:xyz*", defaults))
    assertEquals(json("other:6ad7*", options), json("other:6ad7*", defaults))
  }

  test("exactQuotedValues: a quoted * is no wildcard, a quoted date or number is also searched as text") {
    val options = defaults.copy(exactQuotedValues = true)
    assertEquals(keys("note:\"a*c\"", defaults), Set("star", "noStar"))
    assertEquals(keys("note:\"a*c\"", options), Set("star"))
    assertEquals(keys("note:a*c", options), Set("star", "noStar"))
    assertEquals(keys("note:\"2024-06-15T12:00:00Z\"", defaults), Set.empty[String])
    assertEquals(keys("note:\"2024-06-15T12:00:00Z\"", options), Set("dateText"))
    assertQuery("zip:\"12345\"", options, """{"$or": [{"zip": {"$eq": 12345}}, {"zip": {"$eq": "12345"}}]}""")
    assertQuery("-zip:\"12345\"", options, """{"$and": [{"zip": {"$ne": 12345}}, {"zip": {"$ne": "12345"}}]}""")
    assertQuery("zip:12345", options, """{"zip": {"$eq": 12345}}""")
    assertQuery("name:\"C:\\\\temp*\"", options, """{"name": {"$eq": "C:\\temp*"}}""")
  }

  test("fullDatesOnly: partial dates stay text") {
    val options = defaults.copy(fullDatesOnly = true)
    List("2014-04", "2014-W16-7", "2014-110", "T10\\:00", "2014-4-20", "12345-04-20", "2014-04-31").foreach(
      text => assertEquals(json(s"d:$text", options).getDocument("d").get("$eq").isString, true, text)
    )
    assertQuery("d:2014-04-20", options, """{"d": {"$eq": {"$date": "2014-04-20T00:00:00Z"}}}""")
    assertQuery("d:2014-04-20T10\\:00", options, """{"d": {"$eq": {"$date": "2014-04-20T10:00:00Z"}}}""")
    assertQuery("d:2014-04-20T10\\:00\\:00.5+02\\:00", options, """{"d": {"$eq": {"$date": "2014-04-20T08:00:00.5Z"}}}""")
    assertQuery("d:20140420T100000Z", options, """{"d": {"$eq": {"$date": "2014-04-20T10:00:00Z"}}}""")
    assertEquals(json("d:2014-04", defaults).getDocument("d").get("$eq").isDateTime, true)
  }

  test("timeZone: a date without an offset is read in the time zone, whatever the one of the JVM is") {
    val jvmZone = TimeZone.getDefault
    try
      List("UTC", "Europe/Berlin", "America/New_York").foreach {
        jvm =>
          TimeZone.setDefault(TimeZone.getTimeZone(jvm))
          val berlin = defaults.copy(timeZone = TimeZone.getTimeZone("Europe/Berlin"))
          assertQuery("d:2014-04-19", defaults, """{"d": {"$eq": {"$date": "2014-04-19T00:00:00Z"}}}""")
          assertQuery("d:20140419T224427", defaults, """{"d": {"$eq": {"$date": "2014-04-19T22:44:27Z"}}}""")
          assertQuery("d:2014-04-19", berlin, """{"d": {"$eq": {"$date": "2014-04-18T22:00:00Z"}}}""")
          assertQuery("d:2014-01-19", berlin, """{"d": {"$eq": {"$date": "2014-01-18T23:00:00Z"}}}""")
          assertQuery("d:20140419T224427", berlin, """{"d": {"$eq": {"$date": "2014-04-19T20:44:27Z"}}}""")
          assertQuery("d:2014-04-19T22\\:44\\:27Z", berlin, """{"d": {"$eq": {"$date": "2014-04-19T22:44:27Z"}}}""")
          assertQuery("d:>=2014-04-19", berlin, """{"d": {"$gte": {"$date": "2014-04-18T22:00:00Z"}}}""")
      }
    finally TimeZone.setDefault(jvmZone)
  }

  test("wholeDayUpperBound: an inclusive day contains the whole day") {
    val options = defaults.copy(wholeDayUpperBound = true)
    assertEquals(keys("at:[2024-06-15 TO 2024-06-15]", defaults), Set("midnight"))
    assertEquals(keys("at:[2024-06-15 TO 2024-06-15]", options), Set("midnight", "other"))
    assertEquals(keys("at:<=2024-06-15", options), Set("midnight", "other"))
    assertEquals(keys("at:<2024-06-15", options), Set.empty[String])
    assertEquals(keys("at:* AND -at:[* TO 2024-06-15]", options), Set("nextDay"))
    assertQuery("at:[* TO 2024-06-15T12\\:00]", options, """{"at": {"$lte": {"$date": "2024-06-15T12:00:00Z"}}}""")
    assertQuery("at:<=2024-12-31", options, """{"at": {"$lt": {"$date": "2025-01-01T00:00:00Z"}}}""")
    // the day of the change to summer time has 23 hours
    val berlin = options.copy(timeZone = TimeZone.getTimeZone("Europe/Berlin"))
    assertQuery("at:[* TO 2024-03-31]", berlin, """{"at": {"$lt": {"$date": "2024-03-31T22:00:00Z"}}}""")
  }
}
