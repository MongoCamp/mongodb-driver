package dev.mongocamp.driver.mongodb.sql

import scala.collection.mutable

/** Helpers for quoted text and quoted (dotted) names of a SQL statement. */
private[sql] object SqlNames {

  // quoted text and quoted names
  private[mongodb] val QuotedTextPattern = "'[^']*+(?:''[^']*+)*+'|\"[^\"]*+(?:\"\"[^\"]*+)*+\"|`[^`]*`".r

  private[mongodb] val KeywordPattern =
    "'[^']*+(?:''[^']*+)*+'|\"[^\"]*+(?:\"\"[^\"]*+)*+\"|`[^`]*`|[A-Za-z_]+(?=\\s*\\()|\\b(?i:from|for|both|leading|trailing)\\b|[()]".r
  private[mongodb] val KeywordFunctions = Set("trim", "substring", "substr")

  // the parts of a dotted name; a dot inside "..", `..` or [..] belongs to the part
  def splitName(name: String): List[String] = {
    val parts   = mutable.ListBuffer[String]()
    val current = new StringBuilder
    val noQuote = 0.toChar
    var closing = noQuote
    name.foreach {
      c =>
        if (closing != noQuote) {
          current.append(c)
          if (c == closing) closing = noQuote
        }
        else if (c == '.') {
          parts += current.toString
          current.clear()
        }
        else {
          if (c == '"' || c == '`') closing = c
          else if (c == '[') closing = ']'
          current.append(c)
        }
    }
    parts += current.toString
    parts.toList
  }

  // a dotted name without the quotes of its parts
  def unquoteParts(name: String): String = splitName(name).map(unquoteName).mkString(".")

  // a doubled quote inside the quotes stands for one quote: "x""y" is x"y, `x``y` is x`y
  def unquoteName(part: String): String =
    if (part.length >= 2) {
      val inner = part.substring(1, part.length - 1)
      if (part.head == '"' && part.last == '"') inner.replace("\"\"", "\"")
      else if (part.head == '`' && part.last == '`') inner.replace("``", "`")
      else if (part.head == '[' && part.last == ']') inner
      else part
    }
    else part
}
