package dev.mongocamp.driver.mongodb.database

import munit.FunSuite
import org.mongodb.scala.ConnectionString
import org.mongodb.scala.MongoClientSettings
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.duration.SECONDS

class MongoConfigSuite extends FunSuite {

  test("MongoConfig rejects userName without password and password without userName") {
    val noPassword = intercept[IllegalArgumentException](MongoConfig("config_test", userName = Some("user")).clientSettings)
    assert(noPassword.getMessage.contains("userName and password"))
    intercept[IllegalArgumentException](MongoConfig("config_test", password = Some(Secret("secret"))).clientSettings)
    assert(MongoConfig("config_test", userName = Some("user"), password = Some(Secret("secret"))).clientSettings.getCredential != null)
  }

  test("MongoConfig should be created by database name") {
    val config = MongoConfig("config_test")
    assertEquals(config.database, "config_test")
    val shortDescription = "{hosts=[127.0.0.1:27017], mode=SINGLE, requiredClusterType=UNKNOWN, serverSelectionTimeout='30000 ms'}"
    assertEquals(config.clientSettings.getClusterSettings.getShortDescription, shortDescription)
    assertEquals(config.clientSettings.getApplicationName, "mongocampdb-app")
    assertEquals(config.clientSettings.getClusterSettings.getHosts.size(), 1)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMinSize, 0)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMaxSize, 50)
  }

  test("MongoConfig should be created with Properties") {
    val config = MongoConfig("config_test", host = "localhost", applicationName = "Awesome Application Name")
    assertEquals(config.database, "config_test")
    val shortDescription = "{hosts=[localhost:27017], mode=SINGLE, requiredClusterType=UNKNOWN, serverSelectionTimeout='30000 ms'}"
    assertEquals(config.clientSettings.getClusterSettings.getShortDescription, shortDescription)
    assertEquals(config.clientSettings.getApplicationName, "Awesome Application Name")
    assertEquals(config.clientSettings.getClusterSettings.getHosts.size(), 1)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMinSize, 0)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMaxSize, 50)
  }

  test("MongoConfig should be created by config") {
    val config = MongoConfig.fromPath("config.test.mongo")
    assertEquals(config.database, "mongocamp-unit-test")
    val shortDescription = "{hosts=[localhost:270007], mode=SINGLE, requiredClusterType=UNKNOWN, serverSelectionTimeout='30000 ms'}"
    assertEquals(config.clientSettings.getClusterSettings.getShortDescription, shortDescription)
    assertEquals(config.clientSettings.getApplicationName, "mongocamp-config-test")
    assertEquals(config.clientSettings.getClusterSettings.getHosts.size(), 1)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMinSize, 5)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMaxSize, 100)
    assertEquals(Option(config.clientSettings.getCredential), None)
  }

  test("MongoConfig should be created by config with auth") {
    val config = MongoConfig.fromPath("config.test.auth.mongo")
    assertEquals(config.database, "mongocamp-unit-test")
    val shortDescription = "{hosts=[localhost:270007], mode=SINGLE, requiredClusterType=UNKNOWN, serverSelectionTimeout='30000 ms'}"
    assertEquals(config.clientSettings.getClusterSettings.getShortDescription, shortDescription)
    assertEquals(config.clientSettings.getApplicationName, "mongocamp-config-test-with-auth")
    assertEquals(config.clientSettings.getClusterSettings.getHosts.size(), 1)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMinSize, 5)
    assertEquals(config.clientSettings.getConnectionPoolSettings.getMaxSize, 100)
    assertEquals(config.clientSettings.getCredential.getUserName, "admin_user")
    assertNotEquals(Option(config.clientSettings.getCredential.getPassword), None)
    assertNotEquals(config.clientSettings.getCredential.getPassword.length, 0)
  }

  test("MongoConfig should apply a custom serverSelectionTimeoutMS") {
    val config           = MongoConfig("config_test", serverSelectionTimeoutMS = FiniteDuration(5, SECONDS))
    val shortDescription = "{hosts=[127.0.0.1:27017], mode=SINGLE, requiredClusterType=UNKNOWN, serverSelectionTimeout='5000 ms'}"
    assertEquals(config.clientSettings.getClusterSettings.getShortDescription, shortDescription)
  }

  test("MongoConfig should read serverSelectionTimeoutMS from config") {
    val config = MongoConfig.fromPath("config.test.timeout.mongo")
    assertEquals(config.serverSelectionTimeoutMS, FiniteDuration(5, SECONDS))
    val shortDescription = "{hosts=[localhost:270007], mode=SINGLE, requiredClusterType=UNKNOWN, serverSelectionTimeout='5000 ms'}"
    assertEquals(config.clientSettings.getClusterSettings.getShortDescription, shortDescription)
  }

  test("toString masks the password") {
    val config = MongoConfig("db", userName = Some("user"), password = Some(Secret("s3cret-pw")))
    assert(!config.toString.contains("s3cret-pw"))
    assert(config.toString.contains("user"))
    assertEquals(config.copy(host = "h").password, Some(Secret("s3cret-pw")))
  }

  test("tls is disabled by default") {
    assert(!MongoConfig("db").clientSettings.getSslSettings.isEnabled)
  }

  test("tls can be enabled") {
    assert(MongoConfig("db", tls = true).clientSettings.getSslSettings.isEnabled)
  }

  test("tlsAllowInvalidHostnames is applied") {
    assert(MongoConfig("db", tls = true, tlsAllowInvalidHostnames = true).clientSettings.getSslSettings.isInvalidHostNameAllowed)
  }

  test("tlsAllowInvalidHostnames has no effect without tls") {
    val ssl = MongoConfig("db", tlsAllowInvalidHostnames = true).clientSettings.getSslSettings
    assert(!ssl.isEnabled)
    assert(!ssl.isInvalidHostNameAllowed)
  }

  test("tls from a connection string is not weakened by the default tls flag") {
    val custom = MongoClientSettings.builder().applyConnectionString(new ConnectionString("mongodb://localhost/?tls=true")).build()
    val config = MongoConfig("db", customClientSettings = Some(custom))
    assert(config.tls == false)
    assert(config.clientSettings.getSslSettings.isEnabled)
  }

  test("fromPath reads tls keys") {
    val config = MongoConfig.fromPath("config.test.tls.mongo")
    assert(config.tls)
    assert(config.tlsAllowInvalidHostnames)
    assert(config.clientSettings.getSslSettings.isEnabled)
    assert(config.clientSettings.getSslSettings.isInvalidHostNameAllowed)
    val plain = MongoConfig.fromPath("config.test.mongo")
    assert(!plain.tls)
    assert(!plain.tlsAllowInvalidHostnames)
  }

  test("clientSettings keep the application name of the custom client settings until it is changed") {
    val custom = MongoClientSettings.builder().applicationName("myApp").build()
    val config = MongoConfig("config_test", customClientSettings = Some(custom))
    assertEquals(config.clientSettings.getApplicationName, "myApp")
    config.applicationName = "otherApp"
    assertEquals(config.clientSettings.getApplicationName, "otherApp")
  }

  test("copy after a name change keeps the changed name, also with custom client settings") {
    val custom = MongoClientSettings.builder().applicationName("myApp").build()
    val config = MongoConfig("config_test", customClientSettings = Some(custom))
    config.applicationName = "otherApp"
    assertEquals(config.copy(database = "other_db").clientSettings.getApplicationName, "otherApp")
    assertEquals(config.copy().clientSettings.getApplicationName, "otherApp")
  }

  test("an explicit application name wins over the name of the custom client settings") {
    val custom = MongoClientSettings.builder().applicationName("myApp").build()
    val config = MongoConfig("config_test", applicationName = "explicitApp", customClientSettings = Some(custom))
    assertEquals(config.clientSettings.getApplicationName, "explicitApp")
  }

  test("the name of the custom client settings is used without an explicit application name") {
    val custom = MongoClientSettings.builder().applicationName("myApp").build()
    val config = MongoConfig("config_test", customClientSettings = Some(custom))
    assertEquals(config.clientSettings.getApplicationName, "myApp")
    assertEquals(config.copy(database = "other_db").clientSettings.getApplicationName, "myApp")
  }

  test("custom client settings without a name get the default application name") {
    val custom = MongoClientSettings.builder().build()
    val config = MongoConfig("config_test", customClientSettings = Some(custom))
    assertEquals(config.clientSettings.getApplicationName, MongoConfig.DefaultApplicationName)
  }

  test("extractServerAddressFromString parses IPv6 addresses") {
    val withPort = MongoConfig.extractServerAddressFromString("[::1]:27017")
    assertEquals(withPort.getHost, "::1")
    assertEquals(withPort.getPort, 27017)
    val withoutPort = MongoConfig.extractServerAddressFromString("[::1]")
    assertEquals(withoutPort.getHost, "::1")
    assertEquals(withoutPort.getPort, 27017)
    val plain = MongoConfig.extractServerAddressFromString("localhost:27018")
    assertEquals(plain.getHost, "localhost")
    assertEquals(plain.getPort, 27018)
  }

  test("connectionString brackets IPv6 hosts and parses back") {
    val provider = DatabaseProvider(MongoConfig("config_test", host = "::1", port = 27018))
    assertEquals(provider.connectionString, "mongodb://[::1]:27018/config_test")
    val parsed = new com.mongodb.ConnectionString(provider.connectionString)
    assertEquals(parsed.getHosts.get(0), "[::1]:27018")
    assertEquals(parsed.getDatabase, "config_test")
    val plain = DatabaseProvider(MongoConfig("config_test", host = "localhost", port = 27018))
    assertEquals(plain.connectionString, "mongodb://localhost:27018/config_test")
  }

  test("connectionString of a bracketed IPv6 host and of IPv6 entries of serverAddressList") {
    val bracketed = DatabaseProvider(MongoConfig("config_test", host = "[::1]", port = 27018))
    assertEquals(bracketed.connectionString, "mongodb://[::1]:27018/config_test")
    val withList = DatabaseProvider(
      MongoConfig("config_test", host = "localhost", port = 27017, serverAddressList = List(MongoConfig.extractServerAddressFromString("[::2]:27019")))
    )
    assertEquals(withList.connectionString, "mongodb://localhost:27017,[::2]:27019/config_test")
    assertEquals(new com.mongodb.ConnectionString(withList.connectionString).getHosts.size(), 2)
  }

  test("fromPath without database reports the missing key") {
    val error = intercept[IllegalArgumentException](MongoConfig.fromPath("config.test.nodb"))
    assert(error.getMessage.contains("config.test.nodb.database"), error.getMessage)
  }
}
