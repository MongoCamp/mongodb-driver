package dev.mongocamp.driver.mongodb.jdbc

import java.sql.ResultSet
import scala.collection.mutable.ArrayBuffer

class SelectJDBCSuite extends BaseJdbcSuite {

  private def countRows(rs: ResultSet): Int = {
    var count = 0
    while (rs.next()) count += 1
    count
  }

  test("setMaxRows limits the result set") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(3)
    assertEquals(countRows(stmt.executeQuery("select * from people")), 3)
  }

  test("setMaxRows(0) means unlimited") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(0)
    assertEquals(countRows(stmt.executeQuery("select * from people where age < 30")), 99)
  }

  test("maxRows does not raise an explicit smaller LIMIT") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(10)
    assertEquals(countRows(stmt.executeQuery("select * from people order by id asc limit 2")), 2)
  }

  test("characterization: negative setMaxRows and setFetchSize throw SQLException") {
    val stmt = connection.createStatement()
    intercept[java.sql.SQLException](stmt.setMaxRows(-1))
    intercept[java.sql.SQLException](stmt.setFetchSize(-1))
    assertEquals(stmt.getMaxRows, 0)
  }

  test("characterization: setMaxRows bounds GROUP BY results") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(2)
    assertEquals(countRows(stmt.executeQuery("select age, count(*) as cnt from people group by age")), 2)
  }

  test("characterization: setMaxRows bounds the rows after OFFSET") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(3)
    assertEquals(countRows(stmt.executeQuery("select * from people order by id asc limit 50 offset 10")), 3)
    stmt.setMaxRows(0)
    assertEquals(countRows(stmt.executeQuery("select * from people order by id asc limit 50 offset 10")), 50)
  }

  test("getMaxRows returns the configured value") {
    val stmt = connection.createStatement()
    assertEquals(stmt.getMaxRows, 0)
    stmt.setMaxRows(7)
    assertEquals(stmt.getMaxRows, 7)
  }

  test("getFetchSize returns the configured value") {
    val stmt = connection.createStatement()
    stmt.setFetchSize(25)
    assertEquals(stmt.getFetchSize, 25)
  }

  test("LIKE with prepared statement parameter containing a quote") {
    val insert = connection.createStatement()
    insert.executeUpdate("delete from like_quote_jdbc where name like 'O%'")
    insert.executeUpdate("insert into like_quote_jdbc (name) values ('O''Neil Jr')")
    val ps = connection.prepareStatement("select * from like_quote_jdbc where name like ?")
    ps.setString(1, "O'Neil%")
    val result = ps.executeQuery()
    var count  = 0
    while (result.next()) count += 1
    assertEquals(count, 1)
    connection.createStatement().executeUpdate("delete from like_quote_jdbc where name like 'O%'")
  }

  test("execute simple select") {
    val stmt        = connection.createStatement()
    val result      = stmt.executeQuery("select id, guid, name, age, balance from people where age < 30 order by id asc")
    var i           = 0
    val arrayBuffer = ArrayBuffer[ResultSet]()
    while (result.next()) {
      assertEquals(result.getLong(1), result.getLong("id"))
      assertEquals(result.getString(2), result.getString("guid"))
      assertEquals(result.getString(3), result.getString("name"))
      assertEquals(result.getInt(4), result.getInt("age"))
      assertEquals(result.getDouble(5), result.getDouble("balance"))
      i += 1
      arrayBuffer += result
    }
    assertEquals(arrayBuffer.size, 99)
    assertEquals(i, 99)
  }

  test("execute prepared statement") {
    val preparedStatement = connection.prepareStatement("select * from `mongocamp-unit-test`.people where age < ? order by id asc")
    preparedStatement.setLong(1, 30)
    val result      = preparedStatement.executeQuery()
    var i           = 0
    val arrayBuffer = ArrayBuffer[ResultSet]()
    while (result.next()) {
      i += 1
      arrayBuffer += result
    }
    assertEquals(arrayBuffer.size, 99)
    assertEquals(i, 99)
  }

  test("count on empty table") {
    val stmt   = connection.createStatement()
    val result = stmt.executeQuery("select count(*) as tmp, sum(age) from empty;")
    var i      = 0
    while (result.next()) {
      assertEquals(result.getInt("tmp"), 0)
      assertEquals(result.getInt("sum(age)"), 0)
      i += 1
    }
    assertEquals(i, 1)
  }

  test("select distinct") {
    val stmt   = connection.createStatement()
    val result = stmt.executeQuery("select distinct(favoriteFruit), count(*) from `mongocamp-unit-test`.people order by count(*) desc;")
    result.next()
    assertEquals(result.getString("favoriteFruit"), "strawberry")
    assertEquals(result.getInt("count(*)"), 71)
    assertEquals(result.getString(1), "strawberry")
    assertEquals(result.getInt(2), 71)
  }

}
