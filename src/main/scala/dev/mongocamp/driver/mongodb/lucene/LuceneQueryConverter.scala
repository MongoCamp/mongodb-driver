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
import org.bson.types.ObjectId
import org.joda.time.DateTime
import org.joda.time.DateTimeZone
import org.joda.time.LocalDate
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
    toDocument(query, LuceneQueryOptions(searchWithValueAndString = searchWithValueAndString))
  }

  def toDocument(query: Query, options: LuceneQueryOptions): Bson = getMongoDbSearchMap(query, negated = false, options)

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

  private def getMongoDbSearchMap(query: Query, negated: Boolean, options: LuceneQueryOptions): Map[String, Any] = {
    val searchMapResponse = mutable.Map[String, Any]()
    query match {
      case quoted: QuotedValueQuery if options.exactQuotedValues =>
        appendValueToSearchMap(negated, searchMapResponse, quoted.getTerm.field(), quoted.quotedValue, options, withText = true)
      case booleanQuery: BooleanQuery     => appendBooleanQueryToSearchMap(searchMapResponse, booleanQuery, options, negated)
      case termRangeQuery: TermRangeQuery => appendTermRangeQueryToSearchMap(negated, searchMapResponse, termRangeQuery, options)
      case termQuery: TermQuery           => appendTermQueryToSearchMap(negated, searchMapResponse, termQuery, options)
      case query: PrefixQuery             => appendPrefixQueryToSearchMap(negated, searchMapResponse, query, options)
      case query: WildcardQuery           => appendWildCardQueryToSearchMap(negated, searchMapResponse, query, options)
      case query: PhraseQuery             => appendPhraseQueryToSearchMap(negated, searchMapResponse, query, options)
      // the boost only changes the score, which a filter does not have
      case boostQuery: BoostQuery => searchMapResponse ++= getMongoDbSearchMap(boostQuery.getQuery, negated, options)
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
    options: LuceneQueryOptions,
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
          c => getMongoDbSearchMap(c.query(), c.occur == Occur.MUST_NOT, options)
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
    options: LuceneQueryOptions
  ): Unit = {
    val field      = safeField(termRangeQuery.getField)
    val lowerBound = Option(termRangeQuery.getLowerTerm).map(_.utf8ToString())
    val upperBound = Option(termRangeQuery.getUpperTerm).map(_.utf8ToString())

    if (lowerBound.isEmpty && upperBound.isEmpty) {
      // [* TO *] matches every document with a value
      searchMapResponse.put(field, Map("$exists" -> !negated))
    }
    else {
      val convertBound = (bound: String) => checkAndConvertValue(bound, options)
      // the start of the day after an inclusive day without a time
      val endOfDay = upperBound
        .filter(
          bound => options.wholeDayUpperBound && termRangeQuery.includesUpper() && bound.matches(dayPattern) && convertBound(bound).isInstanceOf[Date]
        )
        .map(
          bound => convertBound(LocalDate.parse(bound).plusDays(1).toString)
        )
        .collect {
          case date: Date => date
        }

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

      val searchWithStringValue = options.searchWithValueAndString && List(lowerBound, upperBound).flatten.exists(
        bound => convertBound(bound) != bound
      )
      val inRangeSearch = endOfDay
        .map(
          end => rangeSearch(convertBound) - "$lte" + ("$lt" -> end)
        )
        .getOrElse(rangeSearch(convertBound))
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
    options: LuceneQueryOptions
  ): Unit = {
    val termText = termQuery.getTerm.text()
    if (containsWildcard(termText)) {
      appendWildCardQueryToSearchMap(negated, searchMapResponse, new WildcardQuery(termQuery.getTerm), options)
    }
    else {
      val text = if (termText.contains("*")) unescape(termText) else termText
      appendValueToSearchMap(negated, searchMapResponse, termQuery.getTerm.field(), text, options, options.searchWithValueAndString)
    }
  }

  private def appendValueToSearchMap(
    negated: Boolean,
    searchMapResponse: mutable.Map[String, Any],
    fieldName: String,
    text: String,
    options: LuceneQueryOptions,
    withText: Boolean
  ): Unit = {
    val field          = safeField(fieldName)
    val convertedValue = checkAndConvertValue(text, options)
    val operator       = if (negated) "$ne" else "$eq"
    if (!withText || convertedValue == text) {
      searchMapResponse.put(field, Map(operator -> convertedValue))
    }
    else {
      searchMapResponse.put(if (negated) "$and" else "$or", List(Map(field -> Map(operator -> convertedValue)), Map(field -> Map(operator -> text))))
    }
  }

  private def appendPrefixQueryToSearchMap(
    negated: Boolean,
    searchMapResponse: mutable.Map[String, Any],
    query: PrefixQuery,
    options: LuceneQueryOptions
  ): Unit = {
    val prefix = query.getPrefix.text()
    if (prefix.isEmpty) {
      appendExistsToSearchMap(negated, searchMapResponse, query.getField)
      return
    }
    val field                      = safeField(query.getField)
    val regexQuery                 = anchoredRegexQuery(s"${literalToRegex(prefix)}$anyText", options)
    val listOfSearches: List[Bson] = List(Map(field -> regexQuery))
    val otherTypes                 = numberSearch(field, regexQuery, prefix, options) ++ objectIdPrefixSearch(field, regexQuery, prefix, options)
    if (negated) {
      searchMapResponse.put("$nor", listOfSearches ++ otherTypes.map(mapToBson))
    }
    else if (otherTypes.nonEmpty) {
      searchMapResponse.put("$or", listOfSearches ++ otherTypes.map(mapToBson))
    }
    else {
      searchMapResponse ++= Map("$and" -> listOfSearches)
    }
  }

  private def mapToBson(map: Map[String, Any]): Bson = map

  // a regular expression only matches text, a number is compared by its decimal text if the pattern can match one
  private def numberSearch(field: String, regexQuery: Map[String, String], literals: String, options: LuceneQueryOptions): List[Map[String, Any]] = {
    if (options.numberWildcards && literals.matches("[0-9.eE+-]*") && literals.exists(_.isDigit)) {
      val path = "$" + field
      List(Map("$expr" -> Map("$cond" -> List(Map("$isNumber" -> path), regexMatch(path, regexQuery, regexQuery("$options")), false))))
    }
    else Nil
  }

  // the hex text of an ObjectId is lower case, the case of the pattern does not matter
  private def objectIdSearch(field: String, regexQuery: Map[String, String], literals: String, options: LuceneQueryOptions): List[Map[String, Any]] = {
    if (options.objectIdWildcards && field == "_id" && literals.matches("[0-9a-fA-F]+")) {
      val isObjectId = Map("$eq" -> List(Map("$type" -> "$_id"), "objectId"))
      List(Map("$expr" -> Map("$cond" -> List(isObjectId, regexMatch("$_id", regexQuery, "is"), false))))
    }
    else Nil
  }

  // a hex prefix is a range of ObjectIds, which the index on _id serves
  private def objectIdPrefixSearch(field: String, regexQuery: Map[String, String], prefix: String, options: LuceneQueryOptions): List[Map[String, Any]] = {
    if (prefix.length > 24) Nil
    else {
      objectIdSearch(field, regexQuery, prefix, options).map(
        _ => Map("_id" -> Map("$gte" -> new ObjectId(prefix.padTo(24, '0')), "$lte" -> new ObjectId(prefix.padTo(24, 'f'))))
      )
    }
  }

  private def regexMatch(path: String, regexQuery: Map[String, String], regexOptions: String): Map[String, Any] =
    Map("$regexMatch" -> Map("input" -> Map("$toString" -> path), "regex" -> regexQuery("$regex"), "options" -> regexOptions))

  // field:* matches every document with a value in the field, a regular expression would only match text
  private def appendExistsToSearchMap(negated: Boolean, searchMapResponse: mutable.Map[String, Any], field: String): Unit = {
    searchMapResponse.put(safeField(field), Map("$exists" -> !negated))
  }

  private def appendWildCardQueryToSearchMap(
    negated: Boolean,
    searchMapResponse: mutable.Map[String, Any],
    query: WildcardQuery,
    options: LuceneQueryOptions
  ): Unit = {
    val text = query.getTerm.text()
    if (text == "*") {
      appendExistsToSearchMap(negated, searchMapResponse, query.getField)
      return
    }
    val field      = safeField(query.getField)
    val regexQuery = anchoredRegexQuery(wildcardToRegex(text), options)
    val literals   = wildcardTokens(text)
      .filterNot(
        token => token == Left('*') || token == Left('?')
      )
      .map(_.merge)
      .mkString
    val otherTypes = numberSearch(field, regexQuery, literals, options) ++ objectIdSearch(field, regexQuery, literals, options)
    if (otherTypes.nonEmpty) {
      searchMapResponse.put(if (negated) "$nor" else "$or", Map[String, Any](field -> regexQuery) :: otherTypes)
    }
    else if (negated) {
      searchMapResponse.put(field, Map("$not" -> regexQuery))
    }
    else {
      searchMapResponse.put(field, regexQuery)
    }
  }

  // a phrase is searched as exact value, MongoCampLuceneQueryParser creates a TermQuery for quoted values, other parsers a PhraseQuery
  private def appendPhraseQueryToSearchMap(
    negated: Boolean,
    searchMapResponse: mutable.Map[String, Any],
    query: PhraseQuery,
    options: LuceneQueryOptions
  ): Unit = {
    val value = query.getTerms.map(_.text()).mkString(" ")
    appendTermQueryToSearchMap(negated, searchMapResponse, new TermQuery(new Term(query.getField, value)), options)
  }

  private def generateRegexQuery(pattern: String, options: String): Map[String, String] = {
    Map("$regex" -> pattern, "$options" -> options)
  }

  private val escapeChar = '\\'

  private val anyText = "(.*?)"

  // The wildcard value has to match the whole value like in lucene and . matches line breaks. A case-sensitive pattern that ends with * has no end: MongoDB only
  // uses the bounds of an index for a plain prefix (`^abc`).
  private def anchoredRegexQuery(regex: String, options: LuceneQueryOptions): Map[String, String] = {
    if (!options.caseSensitive) generateRegexQuery(s"^$regex\\z", "is")
    else if (regex.endsWith(anyText)) generateRegexQuery(s"^${regex.stripSuffix(anyText)}", "s")
    else generateRegexQuery(s"^$regex\\z", "s")
  }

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
      case Left('*') => anyText
      case Left('?') => "."
      case token     => RegexEscape.literal(token.merge)
    }.mkString
  }

  // an all-digit value with a leading zero (zip code, id), quoted or not, is text, not a number and not a date
  private def checkAndConvertValue(s: String, options: LuceneQueryOptions): Any = {
    if (s.matches("0\\d+")) s else convertValue(s, options)
  }

  private def convertValue(s: String, options: LuceneQueryOptions): Any = {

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
        parseDate(s, options).getOrElse(s)
      }
      response
    }
    catch {
      case NonFatal(_) =>
        s
    }
  }

  private val dayPattern = "\\d{4}-\\d{2}-\\d{2}"

  // date values without time zone offset are interpreted in the time zone of the options, by default the one of the JVM
  private def parseDate(s: String, options: LuceneQueryOptions): Option[Date] = {
    // the ISO parser also reads partial forms: a year, a month, a week, a time without a date
    val isoDate =
      if (options.fullDatesOnly && !s.matches(s"$dayPattern(T.*)?")) None
      else Try(new DateTime(s, DateTimeZone.forTimeZone(options.timeZone)).toDate).toOption
    isoDate.orElse(
      datePatterns.view
        .flatMap(
          pattern => {
            val formatter = new SimpleDateFormat(pattern)
            formatter.setLenient(false)
            // a literal 'Z' marks the value as UTC
            formatter.setTimeZone(if (pattern.endsWith("'Z'")) TimeZone.getTimeZone("UTC") else options.timeZone)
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
