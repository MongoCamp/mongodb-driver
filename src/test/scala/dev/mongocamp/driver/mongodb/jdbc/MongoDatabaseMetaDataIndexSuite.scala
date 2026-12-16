package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.MongoDAO
import org.mongodb.scala.bson.collection.immutable.Document
import java.sql.SQLException
import java.util.concurrent.TimeoutException
import munit.FunSuite

class MongoDatabaseMetaDataIndexSuite extends FunSuite {

  private val metaData = new MongoDatabaseMetaData(null)

  test("index read failure is wrapped in SQLException") {
    val e = intercept[SQLException](metaData.readIndexes(throw new TimeoutException("timed out")))
    assert(e.getCause.isInstanceOf[TimeoutException])
  }

  test("SQLException from the index read is not wrapped again") {
    val original = new SQLException("original")
    val e        = intercept[SQLException](metaData.readIndexes(throw original))
    assert(e eq original)
  }

  test("successful index read is returned unchanged (characterization)") {
    assertEquals(metaData.readIndexes(Nil), Nil)
  }

  test("metadata methods wrap provider failures in SQLException") {
    val failing = new DatabaseProvider(MongoConfig("unit-test")) {
      override def databaseNames: List[String]                                = throw new TimeoutException("server selection timed out")
      override def dao(collectionName: String): MongoDAO[Document] = throw new TimeoutException("server selection timed out")
      override def collectionNames(databaseName: String): List[String]        = throw new TimeoutException("server selection timed out")
    }
    val md = new MongoDatabaseMetaData(new MongoJdbcConnection(failing))
    intercept[SQLException](md.getSchemas("", "%"))
    intercept[SQLException](md.getTables(null, null, null, null))
    intercept[SQLException](md.getColumns(null, "%", "%", "%"))
    intercept[SQLException](md.getIndexInfo(null, "db", "t", false, false))
    intercept[SQLException](md.getPrimaryKeys(null, "db", "t"))
  }

}
