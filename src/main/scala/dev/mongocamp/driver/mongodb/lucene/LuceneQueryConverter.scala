package dev.mongocamp.driver.mongodb.lucene

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.exception.NotSupportedException
import dev.mongocamp.driver.mongodb.utils.RegexEscape
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import org.apache.lucene.index.Term
import org.apache.lucene.search._
import org.apache.lucene.search.BooleanClause.Occur
import org.joda.time.DateTime
import org.joda.time.DateTimeZone
import org.mongodb.scala.bson.conversions.Bson
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal
import scala.util.Try

object LuceneQueryConverter extends LazyLogging {

  /** The maximum number of wildcard runs (`*`) in one term, a term with more is rejected (protection against regex backtracking). */
  val MaxWildcardsPerTerm: Int = 10

  /** The maximum length of a wildcard term. */
  val MaxWildcardTermLength: Int = 1000

  def toDocument(query: Query, searchWithValueAndString: Boolean = false): Bson = {
    getMongoDbSearchMap(query, negated = false, searchWithValueAndString)
  }

  def parse(queryString: String, defaultField: String): Query = {
    val analyzer = new MongoCampLuceneAnalyzer()
    try new MongoCampLuceneQueryParser(defaultField, analyzer).parse(queryString)
    catch {
      case e: org.apache.lucene.util.automaton.TooComplexToDeterminizeException =>
        throw new IllegalArgumentException("The query term is too complex: " + e.getMessage, e)
    }
    finally analyzer.close()
  }

  // lucene field names become mongo keys, a $-prefixed segment would inject operators such as $where or $expr
  private def safeField(field: String): String = {
    if (
      field == null || field.isEmpty || field
        .split("\\.", -1)
        .exists(
          segment => segment.isEmpty || segment.startsWith("$")
        )
    ) {
      throw new IllegalArgumentException(s"Invalid field name: '$field' (must not be empty or contain empty segments or segments starting with '$$')")
    }
    field
  }

  // query types without a conversion are rejected, their field is validated first like the converted ones
  private def validateFieldOfOtherQuery(query: Query): Unit = {
    query match {
      case q: FuzzyQuery  => safeField(q.getTerm.field())
      case q: RegexpQuery => safeField(q.getField)
      case _              =>
    }
  }

  private def getMongoDbSearchMap(query: Query, negated: Boolean, searchWithValueAndString: Boolean): Map[String, Any] = {
    val searchMapResponse = mutable.Map[String, Any]()
    query match {
      case booleanQuery: BooleanQuery     => appendBooleanQueryToSearchMap(searchMapResponse, booleanQuery, searchWithValueAndString, negated)
      case termRangeQuery: TermRangeQuery => appendTermRangeQueryToSearchMap(negated, searchMapResponse, termRangeQuery, searchWithValueAndString)
      case termQuery: TermQuery           => appendTermQueryToSearchMap(negated, searchMapResponse, termQuery, searchWithValueAndString)
      case query: PrefixQuery             => appendPrefixQueryToSearchMap(negated, searchMapResponse, query)
      case query: WildcardQuery           => appendWildCardQueryToSearchMap(negated, searchMapResponse, query)
      case query: PhraseQuery             => appendPhraseQueryToSearchMap(negated, searchMapResponse, query, searchWithValueAndString)
      // the boost only changes the score, which a filter does not have
      case boostQuery: BoostQuery => searchMapResponse ++= getMongoDbSearchMap(boostQuery.getQuery, negated, searchWithValueAndString)
      // a negated match all query matches nothing, $nor over the empty filter is always false
      case _: MatchAllDocsQuery    => if (negated) searchMapResponse.put("$nor", List(Map[String, Any]()))
      case query: FieldExistsQuery => appendExistsToSearchMap(negated, searchMapResponse, query.getField)
      case a: Any                  =>
        validateFieldOfOtherQuery(a)
        throw new IllegalArgumentException(s"Unsupported Lucene query type <${a.getClass.getName}>: it can not be converted to a MongoDB filter")
    }
    searchMapResponse.toMap
  }

  private def appendBooleanQueryToSearchMap(
    searchMapResponse: mutable.Map[String, Any],
    booleanQuery: BooleanQuery,
    searchWithValueAndString: Boolean,
    negate: Boolean
  ): Unit = {
    if (booleanQuery.getMinimumNumberShouldMatch > 1) {
      throw new IllegalArgumentException(
        s"minimumShouldMatch greater than 1 is not supported (was ${booleanQuery.getMinimumNumberShouldMatch}): it can not be converted to a MongoDB filter"
      )
    }
    val clauses = booleanQuery.clauses().asScala.toList
    clauses.foreach(
      c =>
        if (c.occur != Occur.MUST && c.occur != Occur.FILTER && c.occur != Occur.SHOULD && c.occur != Occur.MUST_NOT) {
          logger.error(s"Unexpected Occur <${c.occur.name()}>")
          throw new NotSupportedException(s"${c.occur.name()} currently not supported")
        }
    )
    def maps(occurs: Occur*): List[Map[String, Any]] =
      clauses
        .filter(
          c => occurs.contains(c.occur)
        )
        .map(
          c => getMongoDbSearchMap(c.query(), c.occur == Occur.MUST_NOT, searchWithValueAndString)
        )

    // FILTER is MUST without scoring, which does not matter for a MongoDB filter
    val hasRequired = clauses.exists(
      c => c.occur == Occur.MUST || c.occur == Occur.FILTER
    )
    val required = maps(Occur.MUST, Occur.FILTER).filter(_.nonEmpty)
    val excluded = maps(Occur.MUST_NOT)
    val optional = maps(Occur.SHOULD)
    // optional clauses only count without required ones (or with minimumShouldMatch 1), then at least one of them has to match
    val shouldRequired                       = !hasRequired || booleanQuery.getMinimumNumberShouldMatch == 1
    val optionalPart: List[Map[String, Any]] =
      if (!shouldRequired || optional.isEmpty || optional.exists(_.isEmpty)) Nil
      else if (optional.size == 1) optional
      else List(Map[String, Any]("$or" -> optional))

    val parts    = required ++ optionalPart ++ excluded
    val combined = if (parts.size == 1) parts.head else if (parts.isEmpty) Map[String, Any]() else Map[String, Any]("$and" -> parts)
    if (negate) {
      searchMapResponse.put("$nor", List(combined))
    }
    else {
      searchMapResponse ++= combined
    }
  }

  private def appendTermRangeQueryToSearchMap(
    negated: Boolean,
    searchMapResponse: mutable.Map[String, Any],
    termRangeQuery: TermRangeQuery,
    searchWithValueAndString: Boolean
  ): Unit = {
    val field      = safeField(termRangeQuery.getField)
    val lowerBound = Option(termRangeQuery.getLowerTerm).map(_.utf8ToString())
    val upperBound = Option(termRangeQuery.getUpperTerm).map(_.utf8ToString())

    if (lowerBound.isEmpty && upperBound.isEmpty) {
      // [* TO *] matches every document with a value
      searchMapResponse.put(field, Map("$exists" -> !negated))
    }
    else {
      def rangeSearch(convert: String => Any): Map[String, Any] = {
        // the upper bound is added first, like it was before the open ranges
        (upperBound
          .map(
            bound => (if (termRangeQuery.includesUpper()) "$lte" else "$lt") -> convert(bound)
          )
          .toList ++ lowerBound
          .map(
            bound => (if (termRangeQuery.includesLower()) "$gte" else "$gt") -> convert(bound)
          )
          .toList).toMap
      }

      val searchWithStringValue = searchWithValueAndString && List(lowerBound, upperBound).flatten.exists(
        bound => checkAndConvertValue(bound) != bound
      )
      val inRangeSearch       = rangeSearch(checkAndConvertValue)
      val inRangeStringSearch = rangeSearch(identity)
      if (negated) {
        if (searchWithStringValue) {
          searchMapResponse.put("$and", List(Map(field -> Map("$not" -> inRangeSearch)), Map(field -> Map("$not" -> inRangeStringSearch))))
        }
        else {
          searchMapResponse.put(field, Map("$not" -> inRangeSearch))
        }
      }
      else {
        if (searchWithStringValue) {
          searchMapResponse.put("$or", List(Map(field -> inRangeSearch), Map(field -> inRangeStringSearch)))
        }
        else {
          searchMapResponse.put(field, inRangeSearch)
        }
      }
    }
  }

  private def appendTermQueryToSearchMap(
    negated: Boolean,
    searchMapResponse: mutable.Map[String, Any],
    termQuery: TermQuery,
    searchWithValueAndString: Boolean
  ): Unit = {
    val termText = termQuery.getTerm.text()
    if (containsWildcard(termText)) {
      appendWildCardQueryToSearchMap(negated, searchMapResponse, new WildcardQuery(termQuery.getTerm))
    }
    else {
      val text           = if (termText.contains("*")) unescape(termText) else termText
      val convertedValue = checkAndConvertValue(text)
      val field          = safeField(termQuery.getTerm.field())
      if (negated) {
        if (!searchWithValueAndString || convertedValue == text) {
          searchMapResponse.put(field, Map("$ne" -> convertedValue))
        }
        else {
          searchMapResponse.put("$and", List(Map(field -> Map("$ne" -> convertedValue)), Map(field -> Map("$ne" -> text))))
        }
      }
      else {
        if (!searchWithValueAndString || convertedValue == text) {
          searchMapResponse.put(field, Map("$eq" -> convertedValue))
        }
        else {
          searchMapResponse.put("$or", List(Map(field -> Map("$eq" -> convertedValue)), Map(field -> Map("$eq" -> text))))
        }
      }
    }
  }

  private def appendPrefixQueryToSearchMap(negated: Boolean, searchMapResponse: mutable.Map[String, Any], query: PrefixQuery): Unit = {
    if (query.getPrefix.text().isEmpty) {
      appendExistsToSearchMap(negated, searchMapResponse, query.getField)
      return
    }
    val listOfSearches: List[Bson] = List(Map(safeField(query.getField) -> anchoredRegexQuery(s"${literalToRegex(query.getPrefix.text())}(.*?)")))
    if (negated) {
      searchMapResponse.put("$nor", listOfSearches)
    }
    else {
      searchMapResponse ++= Map("$and" -> listOfSearches)
    }
  }

  // field:* matches every document with a value in the field, a regular expression would only match text
  private def appendExistsToSearchMap(negated: Boolean, searchMapResponse: mutable.Map[String, Any], field: String): Unit = {
    searchMapResponse.put(safeField(field), Map("$exists" -> !negated))
  }

  private def appendWildCardQueryToSearchMap(negated: Boolean, searchMapResponse: mutable.Map[String, Any], query: WildcardQuery): Unit = {
    if (query.getTerm.text() == "*") {
      appendExistsToSearchMap(negated, searchMapResponse, query.getField)
      return
    }
    val regexQuery = wildcardRegexQuery(query.getTerm.text())
    if (negated) {
      searchMapResponse.put(safeField(query.getField), Map("$not" -> regexQuery))
    }
    else {
      searchMapResponse.put(safeField(query.getField), regexQuery)
    }
  }

  // a phrase is searched as exact value, MongoCampLuceneQueryParser creates a TermQuery for quoted values, other parsers a PhraseQuery
  private def appendPhraseQueryToSearchMap(
    negated: Boolean,
    searchMapResponse: mutable.Map[String, Any],
    query: PhraseQuery,
    searchWithValueAndString: Boolean
  ): Unit = {
    val value = query.getTerms.map(_.text()).mkString(" ")
    appendTermQueryToSearchMap(negated, searchMapResponse, new TermQuery(new Term(query.getField, value)), searchWithValueAndString)
  }

  private def generateRegexQuery(pattern: String, options: String): Map[String, String] = {
    Map("$regex" -> pattern, "$options" -> options)
  }

  private val escapeChar = '\\'

  // the wildcard value has to match the whole value like in lucene, the search is case-insensitive and . matches line breaks
  private def anchoredRegexQuery(regex: String): Map[String, String] = generateRegexQuery(s"^$regex\\z", "is")

  private def wildcardRegexQuery(value: String): Map[String, String] = anchoredRegexQuery(wildcardToRegex(value))

  private def literalToRegex(value: String): String = RegexEscape.literal(value)

  private def wildcardTokens(value: String): List[Either[Char, Char]] = {
    val tokens = ArrayBuffer[Either[Char, Char]]()
    var index  = 0
    while (index < value.length) {
      val c = value.charAt(index)
      if (c == escapeChar && index + 1 < value.length) {
        index += 1
        tokens += Right(value.charAt(index))
      }
      else if (c == escapeChar) {
        tokens += Right(c)
      }
      else {
        tokens += Left(c)
      }
      index += 1
    }
    tokens.toList
  }

  private def containsWildcard(value: String): Boolean = wildcardTokens(value).contains(Left('*'))

  private def unescape(value: String): String = wildcardTokens(value).map(_.merge).mkString

  private def wildcardToRegex(value: String): String = {
    if (value.length > MaxWildcardTermLength) {
      throw new IllegalArgumentException(s"A wildcard term must not be longer than $MaxWildcardTermLength characters")
    }
    // consecutive * are one wildcard
    val tokens = ArrayBuffer[Either[Char, Char]]()
    wildcardTokens(value).foreach {
      token =>
        if (!(token == Left('*') && tokens.lastOption.contains(Left('*')))) tokens += token
    }
    if (tokens.count(_ == Left('*')) > MaxWildcardsPerTerm) {
      throw new IllegalArgumentException(s"A term must not contain more than $MaxWildcardsPerTerm wildcards (*)")
    }
    tokens.map {
      case Left('*') => "(.*?)"
      case Left('?') => "."
      case token     => RegexEscape.literal(token.merge)
    }.mkString
  }

  // an all-digit value with a leading zero (zip code, id), quoted or not, is text, not a number and not a date
  private def checkAndConvertValue(s: String): Any = {
    if (s.matches("0\\d+")) s else convertValue(s)
  }

  private def convertValue(s: String): Any = {

    def checkOrReturn[A <: Any](f: () => A): Option[A] = {
      try {
        val value = f()
        if (value.toString.equals(s)) {
          Option(value)
        }
        else {
          None
        }
      }
      catch {
        case _: Exception => None
      }
    }

    try {
      val convertedValue: Option[Any] =
        (List() ++ checkOrReturn(
          () => s.toDouble
        ) ++ checkOrReturn(
          () => s.toLong
        ) ++ checkOrReturn(
          () => s.toBoolean
        )).headOption
      val response = convertedValue.getOrElse {
        parseDate(s).getOrElse(s)
      }
      response
    }
    catch {
      case NonFatal(_) =>
        s
    }
  }

  // date values without time zone offset are interpreted in the default time zone of the JVM
  private def parseDate(s: String): Option[Date] = {
    val defaultTimeZone = TimeZone.getDefault
    Try(new DateTime(s, DateTimeZone.forTimeZone(defaultTimeZone)).toDate).toOption.orElse(
      datePatterns.view
        .flatMap(
          pattern => {
            val formatter = new SimpleDateFormat(pattern)
            formatter.setLenient(false)
            // a literal 'Z' marks the value as UTC
            formatter.setTimeZone(if (pattern.endsWith("'Z'")) TimeZone.getTimeZone("UTC") else defaultTimeZone)
            val position = new ParsePosition(0)
            Option(formatter.parse(s, position)).filter(
              date => position.getIndex == s.length && formatter.format(date).length == s.length
            )
          }
        )
        .headOption
    )
  }

  private lazy val datePatterns = List(
    "yyyyMMdd'T'HHmmssSSSZ",
    "yyyyMMdd'T'HHmmssSSS'Z'",
    "yyyyMMdd'T'HHmmssZ",
    "yyyyMMdd'T'HHmmss'Z'",
    "yyyyMMdd'T'HHmmZ",
    "yyyyMMdd'T'HHmm'Z'",
    "yyyyMMdd'T'HHmmssSSS",
    "yyyyMMdd'T'HHmmss",
    "yyyyMMdd'T'HHmm",
    "yyyy-MM-dd'T'HH:mm:ss.SSSZZ",
    "yyyy-MM-dd'T'HH:mm:ssZZ",
    "yyyy-MM-dd'T'HH:mmZZ",
    "yyyy-MM-dd'T'HH:mm:ss.SSS",
    "yyyy-MM-dd'T'HH:mm:ss",
    "yyyy-MM-dd'T'HH:mm"
  )
}
