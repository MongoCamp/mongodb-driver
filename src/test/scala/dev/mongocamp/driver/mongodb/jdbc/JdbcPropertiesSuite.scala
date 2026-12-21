package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import java.util.Properties

class JdbcPropertiesSuite extends BasePersonSuite {
  test("connect with driver properties") {
    DriverManager.registerDriver(new MongoJdbcDriver())
    // #region jdbc-properties
    val url   = "jdbc:mongodb://localhost:27017/mongocamp-unit-test"
    val props = new Properties()
    props.setProperty("auth_database", "admin") // user and password are passed as properties "user" / "password"
    props.setProperty("appName", "my-application")
    val connection = DriverManager.getConnection(url, props)
    // #endregion jdbc-properties
    val resultSet = connection.createStatement().executeQuery("select count(*) as cnt from people")
    assert(resultSet.next())
    assertEquals(resultSet.getLong("cnt"), 200L)
    connection.close()
  }

  test("getURL returns the connection URL without credentials") {
    val props = new Properties()
    val connection = new MongoJdbcDriver().connect("jdbc:mongodb://someuser:secret@localhost:27017/mongocamp-unit-test?appName=url-test", props)
    try {
      assertEquals(connection.getMetaData.getURL, "mongodb://localhost:27017/mongocamp-unit-test?appName=url-test")
    }
    finally {
      connection.close()
    }
  }

  test("getURL removes credential bearing options") {
    val connection = new MongoJdbcDriver().connect(
      "jdbc:mongodb://localhost:27017/mongocamp-unit-test?appName=url-test&authMechanismProperties=AWS_SESSION_TOKEN:secret&sslPassword=pw&tlsCertificateKeyFilePassword=pw2",
      new Properties()
    )
    try {
      assertEquals(connection.getMetaData.getURL, "mongodb://localhost:27017/mongocamp-unit-test?appName=url-test")
    }
    finally {
      connection.close()
    }
    val srvUrl = MongoDatabaseMetaData.withoutCredentials("mongodb+srv://u:p@h/db?authMechanismProperties=A:b")
    assertEquals(srvUrl, "mongodb+srv://h/db")
    // characterization: the returned single-label SRV url is stable and parses again, without a DNS lookup
    assertEquals(MongoDatabaseMetaData.withoutCredentials(srvUrl), srvUrl)
    val noDns: com.mongodb.spi.dns.DnsClient = (_, _) => java.util.Collections.emptyList[String]()
    val reparsed = new com.mongodb.ConnectionString(srvUrl, noDns)
    assertEquals(reparsed.getDatabase, "db")
    assert(reparsed.isSrvProtocol)
  }

  test("getURL falls back to the scheme for an unparsable SRV url") {
    assertEquals(MongoDatabaseMetaData.withoutCredentials("mongodb+srv://u:p@h1.example.com,h2.example.com/db?authMechanismProperties=A:b"), "mongodb+srv://")
  }

  test("appName property info defaults to the config default application name") {
    val info = new MongodbJdbcDriverPropertyInfoHelper().getPropertyInfo.find(_.name == MongodbJdbcDriverPropertyInfoHelper.ApplicationName).get
    assertEquals(info.value, dev.mongocamp.driver.mongodb.database.MongoConfig.DefaultApplicationName)
  }
}
