package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.test.TestServer
import java.sql.Connection
import java.util.Properties

class BaseJdbcSuite extends BasePersonSuite {
  var connection: Connection = null

  override def beforeAll(): Unit = {
    super.beforeAll()
    // #region register-driver
    val connectionProps = new Properties()
    val driver          = new MongoJdbcDriver()
    DriverManager.registerDriver(driver)
    connection = DriverManager.getConnection(
      "jdbc:mongodb://localhost:27017/mongocamp-unit-test?retryWrites=true&loadBalanced=false&serverSelectionTimeoutMS=5000&connectTimeoutMS=10000",
      connectionProps
    )
    // #endregion register-driver
  }

}

/** Test-local stand-in for `java.sql.DriverManager`: the code of the documentation snippets uses literal `localhost:27017` URLs, the test connects to the
  * configured test server (`MONGODB_TEST_HOST` / `MONGODB_TEST_PORT`).
  */
private[jdbc] object DriverManager {
  def registerDriver(driver: java.sql.Driver): Unit = java.sql.DriverManager.registerDriver(driver)

  def getConnection(url: String, props: Properties): java.sql.Connection =
    java.sql.DriverManager.getConnection(url.replace("localhost:27017", TestServer.hostAndPort), props)
}
