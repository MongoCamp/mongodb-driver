package dev.mongocamp.driver.mongodb.jdbc.statement

import scala.collection.mutable

/** Renders JDBC parameters as SQL literals and binds them to `?` placeholders. */
private[jdbc] object SqlParameterRenderer {

  /**
    * Quotes a string as SQL literal (`'` becomes `''`), `null` becomes `NULL`. Backslashes stay untouched: injection safety relies on jsqlparser's default
    * `allowBackslashEscapeCharacter=false`, never enable it (see `JdbcBackslashParameterSuite`).
    */
  def stringLiteral(s: String): String = {
    if (s == null) "NULL" else "'" + s.replace("'", "''") + "'"
  }

  /** Name of the named placeholder of a document or array parameter (1-based index); the value travels as BSON beside the SQL text. */
  def placeholderName(index: Int): String = s"mongocamp_p$index"

  /** SQL text of the placeholder of a document or array parameter. */
  def placeholder(index: Int): String = ":" + placeholderName(index)

  /**
    * Replaces `?` placeholders (1-based, in order) outside of quoted text, quoted identifiers (`"x"`, backticks) and comments. A value gets a leading space unless a blank precedes it, so
    * a sign in front of the `?` never forms a comment (`-?` with -5 is `- -5`). A missing parameter is an SQLException naming its index.
    */
  def bind(sql: String, params: Map[Int, String]): String = {
    val out   = new mutable.StringBuilder(sql.length + 16)
    var i     = 0
    var index = 1
    val n     = sql.length

    def copyQuoted(quote: Char): Unit = {
      out.append(sql.charAt(i))
      i += 1
      var closed = false
      while (i < n && !closed) {
        val c = sql.charAt(i)
        out.append(c)
        i += 1
        if (c == quote) {
          if (i < n && sql.charAt(i) == quote) {
            out.append(quote)
            i += 1
          }
          else {
            closed = true
          }
        }
      }
    }

    while (i < n) {
      val c = sql.charAt(i)
      if (c == '\'' || c == '"' || c == '`') {
        copyQuoted(c)
      }
      else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
        while (i < n && sql.charAt(i) != '\n') {
          out.append(sql.charAt(i))
          i += 1
        }
      }
      else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
        val end = sql.indexOf("*/", i + 2)
        val to  = if (end < 0) n else end + 2
        out.append(sql.substring(i, to))
        i = to
      }
      else if (c == '?') {
        if (out.nonEmpty && !Character.isWhitespace(out.last)) out.append(' ')
        val value = params.getOrElse(index, throw new java.sql.SQLException(s"No value specified for parameter $index"))
        // a negative number in parentheses: the parser rejects a double sign (`- -5`), and `(-5)` is a plain value everywhere
        out.append(if (value.startsWith("-")) "(" + value + ")" else value)
        index += 1
        i += 1
      }
      else {
        out.append(c)
        i += 1
      }
    }
    out.toString()
  }
}
