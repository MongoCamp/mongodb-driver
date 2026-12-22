package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.BatchUpdateException
import java.sql.SQLException
import java.sql.Statement
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.documentToUntypedDocument

/** addBatch / executeBatch. Every test cleans the collections it uses. Tests labelled "RED" fail until the review findings are fixed, "characterization" tests
  * pass already and must stay green.
  */
class JdbcBatchSuite extends BaseJdbcSuite {

  private val coll    = "batch_test"
  private val ref     = "batch_ref"
  private val dupColl = "batch_dup_test"

  private def dao(name: String) = TestDatabase.provider.dao(name)

  private def clean(): Unit = List(coll, ref, dupColl).foreach(
    n => dao(n).drop().result()
  )

  override def beforeAll(): Unit = {
    super.beforeAll()
    clean()
  }

  override def afterAll(): Unit = {
    clean()
    super.afterAll()
  }

  override def beforeEach(context: BeforeEach): Unit = {
    super.beforeEach(context)
    clean()
  }

  private def newStatement(sql: String = null): MongoPreparedStatement = {
    val ps = MongoPreparedStatement(connection.asInstanceOf[MongoJdbcConnection])
    if (sql != null) ps.setSql(sql)
    ps
  }

  // the documents of a collection without _id, as comparable text sorted by n
  private def contents(name: String): List[String] =
    dao(name)
      .find()
      .resultList()
      .map(
        d => (d - "_id").toJson()
      )
      .sorted
      .toList

  test("1000 x (setString, setInt, addBatch) on a parameterized INSERT give 1000 counts of 1, 1000 documents and one round trip") {
    val ps = newStatement(s"INSERT INTO $coll (name, n) VALUES (?, ?)")
    (1 to 1000).foreach {
      i =>
        ps.setString(1, s"name$i")
        ps.setInt(2, i)
        ps.addBatch()
    }
    val counts = ps.executeBatch()
    assertEquals(counts.toList, List.fill(1000)(1))
    assertEquals(dao(coll).count().result(), 1000L)
    assertEquals(ps.batchRoundTrips, 1)
  }

  test("mixed insert, update, delete, insert through addBatch(sql) equals the single executions") {
    def statements(c: String) = List(
      s"INSERT INTO $c (name, n) VALUES ('a', 1)",
      s"INSERT INTO $c (name, n) VALUES ('b', 2)",
      s"UPDATE $c SET name = 'a2' WHERE n = 1",
      s"UPDATE $c SET name = 'a2' WHERE n = 1", // unchanged document: only modified documents count, so 0
      s"DELETE FROM $c WHERE n = 2",
      s"INSERT INTO $c (name, n) VALUES ('c', 3)",
      s"INSERT INTO $c (name, n) VALUES ('d', 4)"
    )
    val single   = newStatement()
    val expected = statements(ref).map(single.executeUpdate)
    assertEquals(expected, List(1, 1, 1, 0, 1, 1, 1))

    val batch = newStatement()
    statements(coll).foreach(batch.addBatch)
    val counts = batch.executeBatch()
    assertEquals(counts.toList, expected)
    assertEquals(contents(coll), contents(ref))
    // merged groups: [insert, insert], [update], [update], [delete], [insert, insert]
    assertEquals(batch.batchRoundTrips, 5)
  }

  test("a multi-row VALUES insert counts its rows") {
    val ps = newStatement()
    ps.addBatch(s"INSERT INTO $coll (name, n) VALUES ('a', 1), ('b', 2)")
    assertEquals(ps.executeBatch().toList, List(2))
    assertEquals(dao(coll).count().result(), 2L)
  }

  test("a SELECT entry is rejected by executeBatch (not by addBatch) and nothing of the batch is executed") {
    val ps = newStatement()
    ps.addBatch(s"INSERT INTO $coll (name, n) VALUES ('a', 1)")
    ps.addBatch(s"SELECT * FROM $coll")
    ps.addBatch(s"INSERT INTO $coll (name, n) VALUES ('b', 2)")
    intercept[BatchUpdateException](ps.executeBatch())
    assertEquals(dao(coll).count().result(), 0L)
  }

  test("a duplicate key in the middle gives a BatchUpdateException with the counts of the completed entries, the batch is cleared") {
    dao(dupColl).createUniqueIndexForField("n").result()
    val ps = newStatement()
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('a', 1)")
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('b', 2)")
    // the first row is inserted, the second violates the unique index
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('c', 3), ('d', 2)")
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('e', 5)")
    val e = intercept[BatchUpdateException](ps.executeBatch())
    assertEquals(e.getUpdateCounts.toList, List(1, 1, Statement.EXECUTE_FAILED))
    assertEquals(dao(dupColl).find().resultList().map(_.getString("name")).sorted.toList, List("a", "b", "c"))
    // cleared afterwards
    assertEquals(ps.executeBatch().toList, List.empty[Int])
    assertEquals(dao(dupColl).count().result(), 3L)
  }

  test("clearBatch drops the added entries") {
    val ps = newStatement()
    ps.addBatch(s"INSERT INTO $coll (name, n) VALUES ('a', 1)")
    ps.addBatch(s"INSERT INTO $coll (name, n) VALUES ('b', 2)")
    ps.clearBatch()
    assertEquals(ps.executeBatch().toList, List.empty[Int])
    assertEquals(dao(coll).count().result(), 0L)
  }

  test("an empty batch returns an empty array") {
    assertEquals(newStatement().executeBatch().toList, List.empty[Int])
  }

  test("parameters stay set after addBatch() and can be reused") {
    val ps = newStatement(s"INSERT INTO $coll (name, n) VALUES (?, ?)")
    ps.setString(1, "same")
    ps.setInt(2, 1)
    ps.addBatch()
    ps.setInt(2, 2) // name stays "same"
    ps.addBatch()
    ps.setInt(2, 3)
    ps.addBatch()
    assertEquals(ps.executeBatch().toList, List(1, 1, 1))
    val docs = dao(coll).find().resultList()
    assertEquals(docs.map(_.getString("name")).distinct.toList, List("same"))
    assertEquals(
      docs
        .map(
          d => d.get("n").map(_.asNumber().intValue()).get
        )
        .sorted
        .toList,
      List(1, 2, 3)
    )
  }

  test("characterization: a closed statement throws SQLException on addBatch and executeBatch") {
    val ps = newStatement(s"INSERT INTO $coll (name, n) VALUES (?, ?)")
    ps.close()
    intercept[SQLException](ps.addBatch())
    intercept[SQLException](ps.addBatch(s"INSERT INTO $coll (name, n) VALUES ('a', 1)"))
    intercept[SQLException](ps.executeBatch())
  }

  test("characterization: a failing single-row INSERT entry is not in the counts (length equals its index)") {
    dao(dupColl).createUniqueIndexForField("n").result()
    val ps = newStatement()
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('a', 1)")
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('b', 2)")
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('c', 1)")
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('d', 4)")
    val e = intercept[BatchUpdateException](ps.executeBatch())
    assertEquals(e.getUpdateCounts.toList, List(1, 1))
    assertEquals(dao(dupColl).count().result(), 2L)
  }

  test("characterization: an insert group failing on its first row reports no count for that entry") {
    dao(dupColl).createUniqueIndexForField("n").result()
    dao(dupColl).insertOne(Document("name" -> "x", "n" -> 1)).result()
    val ps = newStatement()
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('a', 1), ('b', 9)")
    val e = intercept[BatchUpdateException](ps.executeBatch())
    assertEquals(e.getUpdateCounts.toList, List.empty[Int])
    assertEquals(dao(dupColl).count().result(), 1L)
  }

  test("characterization: a failing non-insert entry reports the counts before it, later entries do not run, the batch is cleared") {
    dao(dupColl).createUniqueIndexForField("n").result()
    val ps = newStatement()
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('a', 1)")
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('b', 2)")
    // the update violates the unique index (n = 1 exists already)
    ps.addBatch(s"UPDATE $dupColl SET n = 1 WHERE n = 2")
    ps.addBatch(s"INSERT INTO $dupColl (name, n) VALUES ('c', 3)")
    val e = intercept[BatchUpdateException](ps.executeBatch())
    assertEquals(e.getUpdateCounts.toList, List(1, 1))
    assertEquals(dao(dupColl).count().result(), 2L)
    assertEquals(ps.executeBatch().toList, List.empty[Int])
  }

  test("RED: executeBatch closes an open streaming result set of the statement also for an insert-only batch") {
    dao(ref)
      .insertMany(
        (1 to 5).map(
          i => Document("i" -> i)
        )
      )
      .result()
    val ps = newStatement()
    ps.setFetchSize(1)
    val rs = ps.executeQuery(s"SELECT * FROM $ref").asInstanceOf[MongoDbResultSet]
    assert(!rs.isCancelled)
    ps.addBatch(s"INSERT INTO $coll (name, n) VALUES ('a', 1)")
    ps.executeBatch()
    assert(rs.isCancelled)
  }

  test("RED: addBatch() on a statement without SQL throws SQLException, not NullPointerException") {
    val ps = newStatement()
    intercept[SQLException](ps.addBatch())
  }
}
