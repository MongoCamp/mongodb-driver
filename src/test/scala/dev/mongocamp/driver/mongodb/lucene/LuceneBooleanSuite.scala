package dev.mongocamp.driver.mongodb.lucene

import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause
import org.apache.lucene.search.BooleanQuery
import org.apache.lucene.search.TermQuery
import org.bson.BsonDocument

class LuceneBooleanSuite extends munit.FunSuite {

  private def convert(query: String): BsonDocument =
    LuceneQueryConverter.toDocument(LuceneQueryConverter.parse(query, "default")).toBsonDocument

  private def assertQuery(query: String, expected: String)(implicit loc: munit.Location): Unit =
    assertEquals(convert(query), BsonDocument.parse(expected))

  private val exclusionAfterTerm = """{"$and":[{"name":{"$eq":"x"}},{"status":{"$ne":"deleted"}}]}"""

  test("exclusion after a term is enforced") {
    assertQuery("name:x -status:deleted", exclusionAfterTerm)
  }

  test("exclusion before a term gives the same document") {
    assertQuery("-status:deleted name:x", exclusionAfterTerm)
  }

  test("match all with exclusion keeps only the exclusion") {
    assertQuery("*:* -status:deleted", """{"status":{"$ne":"deleted"}}""")
  }

  test("optional clauses together with an exclusion") {
    assertQuery(
      "a:x OR b:y -c:z",
      """{"$and":[{"$or":[{"a":{"$eq":"x"}},{"b":{"$eq":"y"}}]},{"c":{"$ne":"z"}}]}"""
    )
  }

  test("negated group becomes nor") {
    assertQuery("-(a:x AND b:y)", """{"$nor":[{"$and":[{"a":{"$eq":"x"}},{"b":{"$eq":"y"}}]}]}""")
  }

  test("negated group with mixed operators follows Lucene precedence") {
    assertQuery("-(a:x AND b:y OR c:z)", """{"$nor":[{"$and":[{"a":{"$eq":"x"}},{"b":{"$eq":"y"}}]}]}""")
  }

  test("optional clause next to a required one does not restrict the result") {
    assertQuery("+a:x b:y", """{"a":{"$eq":"x"}}""")
  }

  test("optional match all makes the or part unrestricted") {
    assertQuery("a:x OR *:*", "{}")
  }

  test("minimumShouldMatch greater than one is rejected") {
    val builder = new BooleanQuery.Builder()
    List("a", "b", "c").foreach(field => builder.add(new TermQuery(new Term(field, "x")), BooleanClause.Occur.SHOULD))
    builder.setMinimumNumberShouldMatch(2)
    intercept[IllegalArgumentException](LuceneQueryConverter.toDocument(builder.build()))
  }

}
