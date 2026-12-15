package dev.mongocamp.driver.mongodb.jdbc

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

}
