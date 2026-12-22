package dev.mongocamp.driver.mongodb.sql

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import dev.mongocamp.driver.mongodb.database.ConfigHelper
import java.sql.SQLException
import net.sf.jsqlparser.parser.CCJSqlParser
import net.sf.jsqlparser.parser.StringProvider
import net.sf.jsqlparser.statement.Statement
import scala.jdk.CollectionConverters._

/** Guards, the parse cache and the parser call of `MongoSqlQueryHolder`. */
private[sql] object SqlParsing {

  /** The maximum number of characters the lexer may scan ahead for `[` quoted identifiers (each `[` scans to the next `]` or line break). */
  private[mongodb] val MaxBracketScanLength: Long = 10000000L

  // With square-bracket quotation disabled the lexer still matches `[` (~["\n","\r","]"])* `]` greedily: every `[` scans forward to the next `]`, `\n`
  // or `\r` (or the end of the text) before it backs up to a single `[`. A long run of `[` is therefore quadratic. One backwards pass keeps the
  // nearest following terminator and sums the scan length of every `[`.
  private[mongodb] def bracketScanLength(sql: String): Long = {
    var total      = 0L
    var terminator = sql.length
    var i          = sql.length - 1
    while (i >= 0) {
      val c = sql.charAt(i)
      if (c == ']' || c == '\n' || c == '\r') terminator = i
      else if (c == '[') total += terminator - i
      i -= 1
    }
    total
  }

  // one linear pass over the tokens of the parser's own lexer (so comments, literals and quoted identifiers are skipped exactly like the parser does):
  // the maximum parenthesis depth. A lexer error is not handled here, the normal parse reports it.
  private[mongodb] def maxParenthesisDepth(sql: String): Int = {
    var depth = 0
    var max   = 0
    try {
      val tokenManager =
        new net.sf.jsqlparser.parser.CCJSqlParserTokenManager(new net.sf.jsqlparser.parser.SimpleCharStream(new net.sf.jsqlparser.parser.StringProvider(sql)))
      var token = tokenManager.getNextToken()
      while (token != null && token.kind != net.sf.jsqlparser.parser.CCJSqlParserConstants.EOF) {
        token.image match {
          case "(" =>
            depth += 1
            if (depth > max) max = depth
          case ")" =>
            if (depth > 0) depth -= 1
          case _ =>
        }
        token = tokenManager.getNextToken()
      }
    }
    catch {
      case _: net.sf.jsqlparser.parser.TokenMgrException => ()
      case _: java.io.IOException                        => ()
    }
    max
  }

  private val ParseCacheConfigPath  = "dev.mongocamp.mongodb.sql"
  private val ParseCacheDefaultSize = 256

  private object ParseCacheConfig extends ConfigHelper

  private def newParseCache(size: Long): Option[Cache[String, Statement]] =
    if (size > 0) Some(Caffeine.newBuilder().maximumSize(size).build[String, Statement]()) else None

  // key: the SQL text, value: the parsed statement. The cache shares the Statement between holders, so a holder must never mutate the AST
  // (no setter of the parsed statement is called). Parse errors are not cached. Size 0 turns the cache off.
  @volatile private var parseCache: Option[Cache[String, Statement]] =
    newParseCache(configuredParseCacheSize)

  // an invalid value (not a number) falls back to the default; zero or a negative value turns the cache off
  private def configuredParseCacheSize: Long =
    try ParseCacheConfig.intConfig(ParseCacheConfigPath, "parseCacheSize", ParseCacheDefaultSize).toLong
    catch {
      case _: com.typesafe.config.ConfigException => ParseCacheDefaultSize.toLong
    }

  // texts longer than this are not cached (one-off texts with big literals would only fill the cache)
  private val MaxCachedSqlLength = 16 * 1024

  // number of SQL texts handed to the parser (test seam)
  private[mongodb] val parseCount: java.util.concurrent.atomic.AtomicLong = new java.util.concurrent.atomic.AtomicLong(0)

  // test seam: runs the body with a parse cache of the given size and restores the previous one afterwards
  private[mongodb] def withParseCache[T](size: Long)(body: => T): T = synchronized {
    val previous = parseCache
    parseCache = newParseCache(size)
    try body
    finally parseCache = previous
  }

  // test seam
  private[mongodb] def parseCacheEstimatedSize: Long = parseCache
    .map {
      c =>
        c.cleanUp()
        c.estimatedSize()
    }
    .getOrElse(0L)

  // test seam
  private[mongodb] def parseCacheKeys: Set[String] = parseCache
    .map {
      c =>
        import scala.jdk.CollectionConverters._
        c.asMap().keySet().asScala.toSet
    }
    .getOrElse(Set.empty)

  // identical texts (up to 16 KB) are served from the parse cache
  private[sql] def cachedStatement(sql: String): Statement =
    parseCache match {
      case Some(cache) if sql.length <= MaxCachedSqlLength =>
        cache.get(sql, (key: String) => parse(key))
      case _ => parse(sql)
    }

  private[sql] def parse(sql: String): Statement = {
    parseCount.incrementAndGet()
    if (bracketScanLength(sql) > MaxBracketScanLength) {
      throw new SQLException("The given SQL has too many [ brackets.")
    }
    if (maxParenthesisDepth(sql) > MongoSqlQueryHolder.MaxParenthesisDepth) {
      throw new SQLException(s"The given SQL is nested too deep (more than ${MongoSqlQueryHolder.MaxParenthesisDepth} parentheses).")
    }
    try {
      val jSqlParser = new CCJSqlParser(new StringProvider(sql))
      val statements = jSqlParser.Statements().asScala
      if (statements.size != 1) {
        throw new IllegalArgumentException("only one statement is supported")
      }
      statements.head
    }
    catch {
      case e: net.sf.jsqlparser.parser.ParseException =>
        throw new SQLException("The given SQL is not parsable.", e)
      case e: net.sf.jsqlparser.parser.TokenMgrException =>
        throw new SQLException(s"The given SQL is not parsable: ${e.getMessage}", e)
      case e: StackOverflowError =>
        throw new SQLException("The given SQL is nested too deep.", e)
    }
  }
}
