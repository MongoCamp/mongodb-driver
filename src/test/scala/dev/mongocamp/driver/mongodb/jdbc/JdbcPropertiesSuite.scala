package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import java.sql.DriverManager
import java.util.Properties

class JdbcPropertiesSuite extends BasePersonSuite {
  test("connect with driver properties") {
    DriverManager.registerDriver(new MongoJdbcDriver())
    // #region jdbc-properties
    val props = new Properties()
    props.setProperty("auth_database", "admin") // user and password are passed as properties "user" / "password"
    props.setProperty("appName", "my-application")
    val connection = DriverManager.getConnection("jdbc:mongodb://localhost:27017/mongocamp-unit-test", props)
    // #endregion jdbc-properties
    val resultSet = connection.createStatement().executeQuery("select count(*) as cnt from people")
    assert(resultSet.next())
    assertEquals(resultSet.getLong("cnt"), 200L)
    connection.close()
  }
}
