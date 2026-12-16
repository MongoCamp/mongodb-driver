package dev.mongocamp.driver.mongodb.utils

object RegexEscape {

  val MetaChars = "\\.[]{}()+-|^$/*?"

  def literal(c: Char): String = if (MetaChars.contains(c)) s"\\$c" else c.toString

  def literal(value: String): String = value.map(literal).mkString

}
