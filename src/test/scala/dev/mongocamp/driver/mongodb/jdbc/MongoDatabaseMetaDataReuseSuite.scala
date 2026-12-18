package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.Document
import scala.collection.mutable.ArrayBuffer

class MongoDatabaseMetaDataReuseSuite extends BaseJdbcSuite {

  private val suffix = System.nanoTime().toString
  private val first  = s"reuse_cols_a_$suffix"
  private val second = s"reuse_cols_b_$suffix"

  override def beforeAll(): Unit = {
    super.beforeAll()
    TestDatabase.provider.dao(first).drop().result()
    TestDatabase.provider.dao(second).drop().result()
    TestDatabase.provider.dao(first).insertOne(Document("alpha" -> 1, "bravo" -> "x")).result()
    TestDatabase.provider.dao(second).insertOne(Document("delta" -> 1, "echo" -> "x")).result()
  }

  override def afterAll(): Unit = {
    TestDatabase.provider.dao(first).drop().result()
    TestDatabase.provider.dao(second).drop().result()
    super.afterAll()
  }

  test("getColumns over several tables returns exactly the columns of each table") {
    val rs     = connection.getMetaData.getColumns(null, "mongocamp-unit-test", s"reuse_cols_%_$suffix", null)
    val buffer = ArrayBuffer[(String, String)]()
    while (rs.next()) buffer += ((rs.getString("TABLE_NAME"), rs.getString("COLUMN_NAME")))
    val byTable = buffer.toList.groupBy(_._1).map { case (table, rows) => table -> rows.map(_._2).toList }
    assertEquals(byTable.keySet, Set(first, second))
    assertEquals(byTable(first).sorted, List("_id", "alpha", "bravo"))
    assertEquals(byTable(second).sorted, List("_id", "delta", "echo"))
  }
}
