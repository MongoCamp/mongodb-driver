package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSetMetaData
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import java.sql.CallableStatement
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.ResultSet
import java.sql.ResultSetMetaData
import java.sql.RowIdLifetime
import java.sql.SQLException
import java.sql.SQLFeatureNotSupportedException
import java.sql.Statement

class JdbcSpecBundleSuite extends BaseJdbcSuite {

  // Step 1 probe: does a double-quoted identifier work through JDBC?
  // If this fails, getIdentifierQuoteString must return " " (a single space) instead of "\"".
  test("probe: a double-quoted column identifier works in SELECT") {
    val resultSet = connection.createStatement().executeQuery("SELECT \"name\" FROM people LIMIT 1")
    assert(resultSet.next())
    assert(resultSet.getString("name") != null)
    resultSet.close()
  }

  test("getIdentifierQuoteString returns a double quote (flip to \" \" if the probe test fails)") {
    assertEquals(connection.getMetaData.getIdentifierQuoteString, "\"")
  }

  test("holdability is HOLD_CURSORS_OVER_COMMIT") {
    assertEquals(connection.getHoldability, ResultSet.HOLD_CURSORS_OVER_COMMIT)
    assertEquals(connection.createStatement().getResultSetHoldability, ResultSet.HOLD_CURSORS_OVER_COMMIT)
    assertEquals(connection.prepareStatement("SELECT * FROM people").getResultSetHoldability, ResultSet.HOLD_CURSORS_OVER_COMMIT)
    assert(connection.getMetaData.supportsResultSetHoldability(ResultSet.HOLD_CURSORS_OVER_COMMIT))
  }

  test("getGeneratedKeys returns an empty result set") {
    val keys = connection.createStatement().getGeneratedKeys
    assert(keys != null)
    assert(!keys.next())
    val preparedKeys = connection.prepareStatement("SELECT * FROM people").getGeneratedKeys
    assert(preparedKeys != null)
    assert(!preparedKeys.next())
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
    val statement = connection.createStatement()
    assert(statement.unwrap(classOf[Statement]) eq statement)
    assert(statement.isWrapperFor(classOf[Statement]))
    assert(!statement.isWrapperFor(classOf[String]))
    intercept[SQLException](statement.unwrap(classOf[String]))
    val prepared = connection.prepareStatement("SELECT * FROM people")
    assert(prepared.unwrap(classOf[MongoPreparedStatement]) eq prepared)
    assert(prepared.isWrapperFor(classOf[java.sql.PreparedStatement]))
    assert(!prepared.isWrapperFor(classOf[String]))
    intercept[SQLException](prepared.unwrap(classOf[String]))
  }

  test("ResultSet unwrap and isWrapperFor") {
    val resultSet = connection.createStatement().executeQuery("SELECT * FROM people LIMIT 1")
    assert(resultSet.unwrap(classOf[MongoDbResultSet]) eq resultSet)
    assert(resultSet.unwrap(classOf[ResultSet]) eq resultSet)
    assert(resultSet.isWrapperFor(classOf[MongoDbResultSet]))
    assert(!resultSet.isWrapperFor(classOf[String]))
    intercept[SQLException](resultSet.unwrap(classOf[String]))
  }

  test("ResultSetMetaData unwrap and isWrapperFor") {
    val metaData = connection.createStatement().executeQuery("SELECT * FROM people LIMIT 1").getMetaData
    assert(metaData.unwrap(classOf[MongoDbResultSetMetaData]) eq metaData)
    assert(metaData.unwrap(classOf[ResultSetMetaData]) eq metaData)
    assert(metaData.isWrapperFor(classOf[MongoDbResultSetMetaData]))
    assert(!metaData.isWrapperFor(classOf[String]))
    intercept[SQLException](metaData.unwrap(classOf[String]))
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
    val c = new MongoJdbcDriver().connect(dev.mongocamp.driver.mongodb.test.TestServer.jdbcUrl, new java.util.Properties())
    try {
      c.setNetworkTimeout(java.util.concurrent.Executors.newSingleThreadExecutor(), 1234)
      assertEquals(c.getNetworkTimeout, 1234)
    }
    finally c.close()
  }

  test("nativeSQL returns the statement unchanged") {
    assertEquals(connection.nativeSQL("SELECT 1"), "SELECT 1")
  }

  private def callable: CallableStatement = connection.prepareCall("SELECT * FROM people")

  test("CallableStatement getters by index throw SQLFeatureNotSupportedException") {
    intercept[SQLFeatureNotSupportedException](callable.getInt(1))
    intercept[SQLFeatureNotSupportedException](callable.getString(1))
    intercept[SQLFeatureNotSupportedException](callable.getBigDecimal(1))
    intercept[SQLFeatureNotSupportedException](callable.getObject(1))
    intercept[SQLFeatureNotSupportedException](callable.getTimestamp(1))
  }

  test("CallableStatement getters by name throw SQLFeatureNotSupportedException") {
    intercept[SQLFeatureNotSupportedException](callable.getInt("p"))
    intercept[SQLFeatureNotSupportedException](callable.getString("p"))
    intercept[SQLFeatureNotSupportedException](callable.getBigDecimal("p"))
    intercept[SQLFeatureNotSupportedException](callable.getObject("p"))
    intercept[SQLFeatureNotSupportedException](callable.getTimestamp("p"))
  }
}
