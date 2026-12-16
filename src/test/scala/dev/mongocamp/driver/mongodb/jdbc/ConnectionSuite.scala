package dev.mongocamp.driver.mongodb.jdbc

import com.mongodb.event.ConnectionPoolClosedEvent
import com.mongodb.event.ConnectionPoolListener
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import java.sql.Connection
import java.sql.SQLFeatureNotSupportedException
import java.sql.Savepoint
import java.util.concurrent.Executor
import java.util.Properties

class ConnectionSuite extends BaseJdbcSuite {

  test("new MongoJdbcDriver should return the database provider") {
    val driver = new MongoJdbcDriver()
    val connectionUrl =
      "jdbc:mongodb://localhost:27017/mongocamp-unit-test?retryWrites=true&loadBalanced=false&serverSelectionTimeoutMS=5000&connectTimeoutMS=10000"
    val propertiesInfo = driver.getPropertyInfo(connectionUrl, new Properties())
    assertEquals(propertiesInfo.length, 5)
  }

  test("getDatabaseProvider should return the database provider") {
    assertEquals(connection.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.collections().results().isEmpty, false)
  }

  test("createStatement should return a MongoPreparedStatement") {
    assert(connection.createStatement().isInstanceOf[MongoPreparedStatement])
    assert(connection.createStatement(0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.createStatement(0, 0, 0).isInstanceOf[MongoPreparedStatement])
  }

  test("prepareStatement should return a MongoPreparedStatement") {
    assert(connection.prepareStatement("SELECT * FROM people").isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", 0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", 0, 0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", Array[Int]()).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", Array[String]()).isInstanceOf[MongoPreparedStatement])
  }

  test("prepareCall should return a MongoPreparedStatement") {
    assert(connection.prepareCall("SELECT * FROM people").isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareCall("SELECT * FROM people", 0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareCall("SELECT * FROM people", 0, 0, 0).isInstanceOf[MongoPreparedStatement])
  }

  test("nativeSQL should return the same SQL string") {
    val sql = "SELECT * FROM people"
    assertEquals(connection.nativeSQL(sql), sql)
  }

  test("setAutoCommit should not throw an exception") {
    connection.setAutoCommit(true)
  }

  test("getAutoCommit should return true") {
    assert(connection.getAutoCommit)
  }

  test("commit should not throw an exception") {
    connection.commit()
  }

  test("rollback should not throw an exception") {
    connection.rollback()
  }

  test("getMetaData should return MongoDatabaseMetaData") {
    assert(connection.getMetaData.isInstanceOf[MongoDatabaseMetaData])
  }

  test("setReadOnly should set the connection to read-only") {
    connection.setReadOnly(true)
    assert(connection.isReadOnly)
  }

  test("setCatalog should not throw an exception") {
    connection.setCatalog("testCatalog")
  }

  test("getCatalog should return null") {
    assertEquals(connection.getCatalog, null)
  }

  test("intercept not implemented sql features") {
    intercept[SQLFeatureNotSupportedException](connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED))
    intercept[SQLFeatureNotSupportedException](connection.createNClob())
    intercept[SQLFeatureNotSupportedException](connection.createBlob())
    intercept[SQLFeatureNotSupportedException](connection.createClob())
    intercept[SQLFeatureNotSupportedException](connection.createSQLXML())
    intercept[SQLFeatureNotSupportedException](connection.createStruct("", null))
    intercept[SQLFeatureNotSupportedException](connection.createArrayOf("typeName: String", null))
  }

  test("getTransactionIsolation should return TRANSACTION_NONE") {
    assertEquals(connection.getTransactionIsolation, Connection.TRANSACTION_NONE)
  }

  test("getWarnings should return null") {
    assertEquals(connection.getWarnings, null)
  }

  test("clearWarnings should not throw an exception") {
    connection.clearWarnings()
  }

  test("getTypeMap should return null") {
    assertEquals(connection.getTypeMap, null)
  }

  test("setTypeMap should not throw an exception") {
    connection.setTypeMap(new java.util.HashMap[String, Class[_]]())
  }

  test("setHoldability should not throw an exception") {
    connection.setHoldability(0)
  }

  test("getHoldability should return 0") {
    assertEquals(connection.getHoldability, 0)
  }

  test("setSavepoint should return null") {
    assertEquals(connection.setSavepoint(), null)
  }

  test("setSavepoint with name should return null") {
    assertEquals(connection.setSavepoint("savepoint"), null)
  }

  test("rollback with savepoint should not throw an exception") {
    connection.rollback(null.asInstanceOf[Savepoint])
  }

  test("releaseSavepoint should not throw an exception") {
    connection.releaseSavepoint(null.asInstanceOf[Savepoint])
  }

  test("isValid should return true") {
    assert(connection.isValid(0))
  }

  test("setClientInfo with name and value should not throw an exception") {
    connection.setClientInfo("ApplicationName", "testApp")
  }

  test("setClientInfo with properties should not throw an exception") {
    val properties = new Properties()
    properties.setProperty("ApplicationName", "testApp")
    connection.setClientInfo(properties)
  }

  test("getClientInfo with name should return the application name") {
    connection.setClientInfo("ApplicationName", "testApp")
    assertEquals(connection.getClientInfo("ApplicationName"), "testApp")
  }

  test("getClientInfo should return properties with application name") {
    connection.setClientInfo("ApplicationName", "testApp")
    val properties = connection.getClientInfo
    assertEquals(properties.getProperty("ApplicationName"), "testApp")
  }

  test("getSchema should return the default database name") {
    assertEquals(connection.getSchema, "mongocamp-unit-test")
  }

  test("setSchema should not throw an exception") {
    connection.setSchema("testSchema")
  }

  test("abort should not throw an exception") {
    connection.abort(null.asInstanceOf[Executor])
  }

  test("setNetworkTimeout should not throw an exception") {
    connection.setNetworkTimeout(null.asInstanceOf[Executor], 0)
  }

  test("getNetworkTimeout should return 0") {
    assertEquals(connection.getNetworkTimeout, 0)
  }

  test("unwrap should return null") {
    assertEquals(connection.unwrap(classOf[Connection]), null)
  }

  test("isWrapperFor should return false") {
    assert(!connection.isWrapperFor(classOf[Connection]))
  }

  test("close should close the connection") {
    connection.close()
    assertEquals(connection.isClosed, true)
  }

  test("closing a connection twice is a no-op") {
    val c = new MongoJdbcDriver().connect(
      "jdbc:mongodb://localhost:27017/mongocamp-unit-test?retryWrites=true&loadBalanced=false&serverSelectionTimeoutMS=5000&connectTimeoutMS=10000",
      new Properties()
    )
    c.close()
    c.close()
    assert(c.isClosed)
  }

  test("closing a connection twice releases the client only once") {
    val poolsClosed = new java.util.concurrent.atomic.AtomicInteger(0)
    val listener = new ConnectionPoolListener {
      override def connectionPoolClosed(event: ConnectionPoolClosedEvent): Unit = poolsClosed.incrementAndGet()
    }
    val provider = DatabaseProvider(MongoConfig.fromPath("unit.test.mongo").copy(connectionPoolListener = List(listener)))
    val c        = new MongoJdbcConnection(provider)
    c.createStatement().executeQuery("select * from people limit 1").close()
    c.close()
    val afterFirstClose = poolsClosed.get()
    assert(afterFirstClose > 0, "closing the connection must release the client")
    c.close()
    assertEquals(poolsClosed.get(), afterFirstClose, "a second close must not release the client again")
  }

  test("closing a statement twice is a no-op") {
    val c = new MongoJdbcDriver().connect(
      "jdbc:mongodb://localhost:27017/mongocamp-unit-test?retryWrites=true&loadBalanced=false&serverSelectionTimeoutMS=5000&connectTimeoutMS=10000",
      new Properties()
    )
    try {
      val statement = c.createStatement()
      statement.close()
      statement.close()
      assert(statement.isClosed)
    }
    finally c.close()
  }

  test("using a closed statement still throws SQLException") {
    val c = new MongoJdbcDriver().connect(
      "jdbc:mongodb://localhost:27017/mongocamp-unit-test?retryWrites=true&loadBalanced=false&serverSelectionTimeoutMS=5000&connectTimeoutMS=10000",
      new Properties()
    )
    try {
      val statement = c.createStatement()
      statement.close()
      intercept[java.sql.SQLException](statement.executeQuery("select 1"))
    }
    finally c.close()
  }

  private def withConfig[T](url: String, props: Properties = new Properties())(f: dev.mongocamp.driver.mongodb.database.MongoConfig => T): T = {
    val c = new MongoJdbcDriver().connect(url, props)
    try f(c.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.config)
    finally c.close()
  }

  private def settingsOf(url: String, props: Properties = new Properties()) = withConfig(url, props)(_.clientSettings)

  private def credProps(user: String, password: Option[String], authDb: Option[String] = None): Properties = {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthUser, user)
    password.foreach(props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthPassword, _))
    authDb.foreach(props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthDatabase, _))
    props
  }

  test("ApplicationName property and default application name are kept") {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.ApplicationName, "my-app")
    assertEquals(settingsOf("jdbc:mongodb://localhost:27017/db", props).getApplicationName, "my-app")
    assertEquals(settingsOf("jdbc:mongodb://localhost:27017/db").getApplicationName, "mongocampdb-app")
    assertEquals(settingsOf("jdbc:mongodb://localhost:27017/db?appName=urlApp", props).getApplicationName, "urlApp")
  }

  test("URL authSource applies to credentials from properties, then authDatabase property, then admin") {
    assertEquals(settingsOf("jdbc:mongodb://localhost/db?authSource=authdb", credProps("u", Some("p"), Some("propdb"))).getCredential.getSource, "authdb")
    assertEquals(settingsOf("jdbc:mongodb://localhost/db?AUTHSOURCE=authdb", credProps("u", Some("p"))).getCredential.getSource, "authdb")
    assertEquals(settingsOf("jdbc:mongodb://localhost/db", credProps("u", Some("p"), Some("propdb"))).getCredential.getSource, "propdb")
    assertEquals(settingsOf("jdbc:mongodb://localhost/db", credProps("u", Some("p"))).getCredential.getSource, "admin")
  }

  test("user property without password creates no credential") {
    assertEquals(settingsOf("jdbc:mongodb://localhost/db", credProps("u", None)).getCredential, null)
  }

  test("pool defaults are kept unless URL overrides them") {
    val defaults = settingsOf("jdbc:mongodb://localhost/db").getConnectionPoolSettings
    assertEquals(defaults.getMaxSize, 50)
    assertEquals(defaults.getMinSize, 0)
    assertEquals(defaults.getMaxConnectionIdleTime(java.util.concurrent.TimeUnit.SECONDS), 60L)
    assertEquals(settingsOf("jdbc:mongodb://localhost/db?maxPoolSize=7").getConnectionPoolSettings.getMaxSize, 7)
  }

  test("user name from URL credentials is exposed in the config") {
    assertEquals(withConfig("jdbc:mongodb://u:p@localhost/db")(_.userName), Some("u"))
  }

  test("connect applies tls, authSource, replicaSet and credentials from URL") {
    val s = settingsOf("jdbc:mongodb://u:p%40ss@localhost:27017/db?tls=true&authSource=authdb&replicaSet=rs0")
    assert(s.getSslSettings.isEnabled)
    assertEquals(s.getCredential.getSource, "authdb")
    assertEquals(s.getCredential.getUserName, "u")
    assertEquals(new String(s.getCredential.getPassword), "p@ss")
    assertEquals(s.getClusterSettings.getRequiredReplicaSetName, "rs0")
  }

  test("properties user/password are used when URL has no credentials") {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthUser, "propUser")
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthPassword, "propPw")
    val s = settingsOf("jdbc:mongodb://localhost:27017/db", props)
    assertEquals(s.getCredential.getUserName, "propUser")
    assertEquals(new String(s.getCredential.getPassword), "propPw")
  }

  test("URL credentials take precedence over properties") {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthUser, "propUser")
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthPassword, "propPw")
    assertEquals(settingsOf("jdbc:mongodb://u:p@localhost:27017/db", props).getCredential.getUserName, "u")
  }

  test("connection without tls option stays plain") {
    val s = settingsOf("jdbc:mongodb://localhost:27017/db")
    assert(!s.getSslSettings.isEnabled)
    assertEquals(s.getCredential, null)
  }

  test("URL timeouts are applied") {
    val s = settingsOf("jdbc:mongodb://localhost:27017/db?serverSelectionTimeoutMS=1234&retryWrites=false")
    assertEquals(s.getClusterSettings.getServerSelectionTimeout(java.util.concurrent.TimeUnit.MILLISECONDS), 1234L)
    assertEquals(s.getRetryWrites, false)
  }

  test("mongodb+srv URL is accepted") {
    val d = new MongoJdbcDriver()
    assert(d.acceptsURL("jdbc:mongodb+srv://cluster.example.com/db"))
    assert(d.acceptsURL("mongodb+srv://cluster.example.com/db"))
  }
}
