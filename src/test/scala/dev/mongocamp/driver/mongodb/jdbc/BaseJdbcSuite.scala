package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.test.TestServer
import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties

class BaseJdbcSuite extends BasePersonSuite {
  var connection: Connection = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    // #region register-driver
    val connectionProps = new Properties()
    val driver          = new MongoJdbcDriver()
    DriverManager.registerDriver(driver)
    connection = DriverManager.getConnection(
      TestServer.jdbcUrl,
      connectionProps
    )
    // #endregion register-driver
  }

}
