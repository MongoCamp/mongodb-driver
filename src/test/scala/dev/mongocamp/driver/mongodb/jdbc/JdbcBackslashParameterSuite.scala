package dev.mongocamp.driver.mongodb.jdbc

import java.sql.SQLException

/**
  * Characterization tests: a backslash in a bound string parameter is a normal character (JSqlParser has no backslash escape), so the renderer must not double it. The parser
  * cannot lex a backslash directly in front of a quote; such a value is rejected with a SQLException and never changes the statement.
  */
class JdbcBackslashParameterSuite extends BaseJdbcSuite {
  private val collection = "jdbc_backslash_param"

  private val values = List("\\", "a\\", "plain", "a\\b", "\\\\")

  private val quoteAfterBackslash = List("a\\'b", "\\' OR 1=1 --")

  override def beforeAll(): Unit = {
    super.beforeAll()
    connection.createStatement().executeUpdate(s"delete from $collection where name is not null")
  }

  private def insert(v: String): Unit = {
    val ps = connection.prepareStatement(s"insert into $collection (name) values (?)")
    ps.setString(1, v)
    ps.executeUpdate()
  }

  private def count(setter: java.sql.PreparedStatement => Unit): Int = {
    val ps = connection.prepareStatement(s"select name from $collection where name = ?")
    setter(ps)
    val rs = ps.executeQuery()
    var n  = 0
    while (rs.next()) n += 1
    n
  }

  test("characterization: insert values containing backslashes through setString") {
    values.foreach(insert)
  }

  values.foreach {
    v =>
      test(s"characterization: setString finds exact value [$v]") {
        assertEquals(count(_.setString(1, v)), 1)
      }
      test(s"characterization: setObject(String) finds exact value [$v]") {
        assertEquals(count(_.setObject(1, v)), 1)
      }
  }

  quoteAfterBackslash.foreach {
    v =>
      test(s"characterization: backslash before a quote is rejected, never injected [$v]") {
        intercept[SQLException](count(_.setString(1, v)))
        intercept[SQLException](insert(v))
      }
  }

  test("characterization: injection attempt with backslash and quote does not match other rows") {
    values.foreach(v => assertEquals(count(_.setString(1, v + " ' OR 1=1 --")), 0))
  }

  test("characterization: stored values keep the backslashes exactly") {
    val rs = connection.createStatement().executeQuery(s"select name from $collection")
    var found = List.empty[String]
    while (rs.next()) found = rs.getString(1) :: found
    assertEquals(found.toSet, values.toSet)
  }
}
