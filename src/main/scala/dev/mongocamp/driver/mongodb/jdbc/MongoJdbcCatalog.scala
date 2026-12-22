package dev.mongocamp.driver.mongodb.jdbc

// one catalog name for DatabaseMetaData and ResultSetMetaData, so both report the same value
private[jdbc] object MongoJdbcCatalog {
  val Name = "mongodb"
}
