package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSetMetaData
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import dev.mongocamp.driver.mongodb.test.TestServer
import java.sql.CallableStatement
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.ResultSet
import java.sql.ResultSetMetaData
import java.sql.RowIdLifetime
import java.sql.SQLException
import java.sql.SQLFeatureNotSupportedException
import java.sql.Statement
import java.util.concurrent.Executor

class JdbcSpecBundleSuite extends BaseJdbcSuite {

  private val directExecutor: Executor = new Executor {
    override def execute(command: Runnable): Unit = command.run()
  }

  private def withStatement[A](body: Statement => A): A = {
    val statement = connection.createStatement()
    try body(statement)
    finally statement.close()
  }

  private def rowsOf(sql: String): List[String] = withStatement {
    statement =>
      val resultSet = statement.executeQuery(sql)
      try {
        val rows = scala.collection.mutable.ListBuffer.empty[String]
        while (resultSet.next()) rows += resultSet.getString("name")
        rows.toList
      }
      finally resultSet.close()
  }

  // probe: a double-quoted identifier works through JDBC, so getIdentifierQuoteString returns a double quote
  test("probe: a double-quoted column and table identifier gives the same rows as the unquoted SELECT") {
    val quoted   = rowsOf("SELECT \"name\" FROM \"people\" ORDER BY \"name\"")
    val unquoted = rowsOf("SELECT name FROM people ORDER BY name")
    assert(quoted.nonEmpty)
    assertEquals(quoted, unquoted)
  }

  test("getIdentifierQuoteString returns a double quote") {
    assertEquals(connection.getMetaData.getIdentifierQuoteString, "\"")
  }

  test("holdability is HOLD_CURSORS_OVER_COMMIT") {
    assertEquals(connection.getHoldability, ResultSet.HOLD_CURSORS_OVER_COMMIT)
    withStatement(
      statement => assertEquals(statement.getResultSetHoldability, ResultSet.HOLD_CURSORS_OVER_COMMIT)
    )
    val prepared = connection.prepareStatement("SELECT * FROM people")
    try assertEquals(prepared.getResultSetHoldability, ResultSet.HOLD_CURSORS_OVER_COMMIT)
    finally prepared.close()
    assert(connection.getMetaData.supportsResultSetHoldability(ResultSet.HOLD_CURSORS_OVER_COMMIT))
  }

  test("ResultSet.getHoldability is HOLD_CURSORS_OVER_COMMIT and throws on a closed result set") {
    withStatement {
      statement =>
        val resultSet = statement.executeQuery("SELECT * FROM people LIMIT 1")
        assertEquals(resultSet.getHoldability, ResultSet.HOLD_CURSORS_OVER_COMMIT)
        resultSet.close()
        intercept[SQLException](resultSet.getHoldability)
    }
  }

  test("getGeneratedKeys returns an empty result set") {
    withStatement {
      statement =>
        val keys = statement.getGeneratedKeys
        assert(keys != null)
        assert(!keys.next())
        keys.close()
    }
    val prepared = connection.prepareStatement("SELECT * FROM people")
    try {
      val preparedKeys = prepared.getGeneratedKeys
      assert(preparedKeys != null)
      assert(!preparedKeys.next())
      preparedKeys.close()
    }
    finally prepared.close()
  }

  test("DatabaseMetaData reports ROWID_UNSUPPORTED, mixed case identifiers and table correlation names") {
    val metaData = connection.getMetaData
    assertEquals(metaData.getRowIdLifetime, RowIdLifetime.ROWID_UNSUPPORTED)
    assert(metaData.supportsMixedCaseIdentifiers())
    assert(metaData.supportsTableCorrelationNames())
  }

  test("Connection.unwrap and isWrapperFor") {
    assert(connection.unwrap(classOf[MongoJdbcConnection]) eq connection)
    assert(connection.unwrap(classOf[Connection]) eq connection)
    assert(connection.isWrapperFor(classOf[MongoJdbcConnection]))
    assert(connection.isWrapperFor(classOf[Connection]))
    assert(!connection.isWrapperFor(classOf[String]))
    intercept[SQLException](connection.unwrap(classOf[String]))
  }

  test("Statement and PreparedStatement unwrap and isWrapperFor") {
    withStatement {
      statement =>
        assert(statement.unwrap(classOf[Statement]) eq statement)
        assert(statement.isWrapperFor(classOf[Statement]))
        assert(!statement.isWrapperFor(classOf[String]))
        intercept[SQLException](statement.unwrap(classOf[String]))
    }
    val prepared = connection.prepareStatement("SELECT * FROM people")
    try {
      assert(prepared.unwrap(classOf[MongoPreparedStatement]) eq prepared)
      assert(prepared.isWrapperFor(classOf[java.sql.PreparedStatement]))
      assert(!prepared.isWrapperFor(classOf[String]))
      intercept[SQLException](prepared.unwrap(classOf[String]))
    }
    finally prepared.close()
  }

  test("ResultSet unwrap and isWrapperFor") {
    withStatement {
      statement =>
        val resultSet = statement.executeQuery("SELECT * FROM people LIMIT 1")
        try {
          assert(resultSet.unwrap(classOf[MongoDbResultSet]) eq resultSet)
          assert(resultSet.unwrap(classOf[ResultSet]) eq resultSet)
          assert(resultSet.isWrapperFor(classOf[MongoDbResultSet]))
          assert(!resultSet.isWrapperFor(classOf[String]))
          intercept[SQLException](resultSet.unwrap(classOf[String]))
        }
        finally resultSet.close()
    }
  }

  test("ResultSetMetaData unwrap and isWrapperFor") {
    withStatement {
      statement =>
        val resultSet = statement.executeQuery("SELECT * FROM people LIMIT 1")
        try {
          val metaData = resultSet.getMetaData
          assert(metaData.unwrap(classOf[MongoDbResultSetMetaData]) eq metaData)
          assert(metaData.unwrap(classOf[ResultSetMetaData]) eq metaData)
          assert(metaData.isWrapperFor(classOf[MongoDbResultSetMetaData]))
          assert(!metaData.isWrapperFor(classOf[String]))
          intercept[SQLException](metaData.unwrap(classOf[String]))
        }
        finally resultSet.close()
    }
  }

  test("DatabaseMetaData unwrap and isWrapperFor") {
    val metaData = connection.getMetaData
    assert(metaData.unwrap(classOf[MongoDatabaseMetaData]) eq metaData)
    assert(metaData.unwrap(classOf[DatabaseMetaData]) eq metaData)
    assert(metaData.isWrapperFor(classOf[MongoDatabaseMetaData]))
    assert(!metaData.isWrapperFor(classOf[String]))
    intercept[SQLException](metaData.unwrap(classOf[String]))
  }

  test("setNetworkTimeout is remembered by getNetworkTimeout") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new java.util.Properties())
    try {
      c.setNetworkTimeout(directExecutor, 1234)
      assertEquals(c.getNetworkTimeout, 1234)
    }
    finally c.close()
  }

  test("nativeSQL returns the statement unchanged") {
    assertEquals(connection.nativeSQL("SELECT 1"), "SELECT 1")
  }

  private def withCallable[A](body: CallableStatement => A): A = {
    val callable = connection.prepareCall("SELECT * FROM people")
    try body(callable)
    finally callable.close()
  }

  test("every CallableStatement getter by index throws SQLFeatureNotSupportedException with an OUT parameter message") {
    withCallable {
      callable =>
        val getters: List[(String, () => Any)] = List(
          "getString" -> (
            () => callable.getString(1)
          ),
          "getBoolean" -> (
            () => callable.getBoolean(1)
          ),
          "getByte" -> (
            () => callable.getByte(1)
          ),
          "getShort" -> (
            () => callable.getShort(1)
          ),
          "getInt" -> (
            () => callable.getInt(1)
          ),
          "getLong" -> (
            () => callable.getLong(1)
          ),
          "getFloat" -> (
            () => callable.getFloat(1)
          ),
          "getDouble" -> (
            () => callable.getDouble(1)
          ),
          "getBigDecimal" -> (
            () => callable.getBigDecimal(1)
          ),
          "getBytes" -> (
            () => callable.getBytes(1)
          ),
          "getDate" -> (
            () => callable.getDate(1)
          ),
          "getTime" -> (
            () => callable.getTime(1)
          ),
          "getTimestamp" -> (
            () => callable.getTimestamp(1)
          ),
          "getObject" -> (
            () => callable.getObject(1)
          ),
          "getRef" -> (
            () => callable.getRef(1)
          ),
          "getBlob" -> (
            () => callable.getBlob(1)
          ),
          "getClob" -> (
            () => callable.getClob(1)
          ),
          "getArray" -> (
            () => callable.getArray(1)
          ),
          "getURL" -> (
            () => callable.getURL(1)
          ),
          "getRowId" -> (
            () => callable.getRowId(1)
          ),
          "getNClob" -> (
            () => callable.getNClob(1)
          ),
          "getSQLXML" -> (
            () => callable.getSQLXML(1)
          ),
          "getNString" -> (
            () => callable.getNString(1)
          ),
          "getNCharacterStream" -> (
            () => callable.getNCharacterStream(1)
          ),
          "getCharacterStream" -> (
            () => callable.getCharacterStream(1)
          ),
          "wasNull" -> (
            () => callable.wasNull()
          ),
          "registerOutParameter" -> (
            () => callable.registerOutParameter(1, java.sql.Types.INTEGER)
          )
        )
        getters.foreach {
          case (name, call) =>
            val exception = intercept[SQLFeatureNotSupportedException](call())
            assert(exception.getMessage != null && exception.getMessage.contains("OUT parameters are not supported"), name)
        }
    }
  }

  test("CallableStatement getters by name throw SQLFeatureNotSupportedException") {
    withCallable {
      callable =>
        intercept[SQLFeatureNotSupportedException](callable.getInt("p"))
        intercept[SQLFeatureNotSupportedException](callable.getString("p"))
        intercept[SQLFeatureNotSupportedException](callable.getBigDecimal("p"))
        intercept[SQLFeatureNotSupportedException](callable.getObject("p"))
        intercept[SQLFeatureNotSupportedException](callable.getTimestamp("p"))
    }
  }
}
