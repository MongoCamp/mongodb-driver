package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.statement.SqlParameterRenderer

class SqlParameterRendererSuite extends munit.FunSuite {

  test("stringLiteral escapes single quotes") {
    assertEquals(SqlParameterRenderer.stringLiteral("O'Brien"), "'O''Brien'")
  }

  test("stringLiteral keeps backslash and maps null to NULL") {
    assertEquals(SqlParameterRenderer.stringLiteral("a\\b"), "'a\\b'")
    assertEquals(SqlParameterRenderer.stringLiteral(null), "NULL")
  }

  test("injection payload stays a single literal") {
    val sql = SqlParameterRenderer.bind("SELECT * FROM t WHERE a = ?", Map(1 -> SqlParameterRenderer.stringLiteral("x' OR '1'='1")))
    assertEquals(sql, "SELECT * FROM t WHERE a = 'x'' OR ''1''=''1'")
  }

  test("question mark inside literal is not a placeholder") {
    assertEquals(SqlParameterRenderer.bind("SELECT * FROM t WHERE a = 'what?' AND b = ?", Map(1 -> "5")), "SELECT * FROM t WHERE a = 'what?' AND b = 5")
  }

  test("question mark inside double quoted identifier is not a placeholder") {
    assertEquals(SqlParameterRenderer.bind("SELECT \"a?\" FROM t WHERE b = ?", Map(1 -> "5")), "SELECT \"a?\" FROM t WHERE b = 5")
  }

  test("question mark in line comment is skipped") {
    assertEquals(SqlParameterRenderer.bind("SELECT * FROM t -- ?\nWHERE a = ?", Map(1 -> "5")), "SELECT * FROM t -- ?\nWHERE a = 5")
  }

  test("question mark in block comment is skipped") {
    assertEquals(SqlParameterRenderer.bind("SELECT * FROM t /* ? */ WHERE a = ?", Map(1 -> "5")), "SELECT * FROM t /* ? */ WHERE a = 5")
  }

  test("escaped quote inside literal does not end the literal") {
    assertEquals(SqlParameterRenderer.bind("SELECT * FROM t WHERE a = 'it''s ?' AND b = ?", Map(1 -> "5")), "SELECT * FROM t WHERE a = 'it''s ?' AND b = 5")
  }

  test("value containing question mark is not re-substituted") {
    val sql = SqlParameterRenderer.bind("SELECT * FROM t WHERE a = ? AND b = ?", Map(1 -> "'a?b'", 2 -> "7"))
    assertEquals(sql, "SELECT * FROM t WHERE a = 'a?b' AND b = 7")
  }

  test("comment sequences inside a bound string value stay inside the literal") {
    val lit1 = SqlParameterRenderer.stringLiteral("x' -- ")
    val lit2 = SqlParameterRenderer.stringLiteral("/* y")
    val sql  = SqlParameterRenderer.bind("SELECT * FROM t WHERE a = ? AND b = ?", Map(1 -> lit1, 2 -> lit2))
    assertEquals(sql, "SELECT * FROM t WHERE a = 'x'' -- ' AND b = '/* y'")
  }

  test("missing parameter is an SQLException naming its index") {
    val error = intercept[java.sql.SQLException](SqlParameterRenderer.bind("SELECT * FROM t WHERE a = ? AND b = ?", Map(2 -> "1")))
    assert(error.getMessage.contains("parameter 1"), error.getMessage)
  }

  test("a negative number is wrapped in parentheses after a sign, so no comment and no double sign is formed") {
    assertEquals(SqlParameterRenderer.bind("SELECT * FROM t WHERE a = -?", Map(1 -> "-5")), "SELECT * FROM t WHERE a = - (-5)")
  }

  test("question mark inside a backtick identifier is not a placeholder") {
    assertEquals(SqlParameterRenderer.bind("select `a?b` from t where x = ?", Map(1 -> "'v'")), "select `a?b` from t where x = 'v'")
  }

  test("characterization: bind on a 1 MB statement with 10 000 placeholders returns the right text") {
    val filler = "x" * 100
    val sql    = (1 to 10000)
      .map(
        _ => filler + " ?"
      )
      .mkString(" ")
    val params = (1 to 10000)
      .map(
        i => i -> i.toString
      )
      .toMap
    val expected = (1 to 10000)
      .map(
        i => filler + " " + i
      )
      .mkString(" ")
    assert(sql.length >= 1000000)
    assertEquals(SqlParameterRenderer.bind(sql, params), expected)
  }
}
