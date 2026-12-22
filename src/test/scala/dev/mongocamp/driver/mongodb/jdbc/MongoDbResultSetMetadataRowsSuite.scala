package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSetMetaData
import dev.mongocamp.driver.mongodb.jdbc.resultSet.NestedPath
import dev.mongocamp.driver.mongodb.jdbc.resultSet.RowSource
import munit.FunSuite
import org.mongodb.scala.bson.collection.immutable.Document

// item 2 of fix round 3: the seam `onMetadataRows` replaces the field that kept the metadata rows
class MongoDbResultSetMetadataRowsSuite extends FunSuite {

  private def sourceOf(rows: Vector[Document]): RowSource = new RowSource {
    override def hasNext: Boolean                 = false
    override def next(): Document                 = throw new NoSuchElementException
    override def close(): Unit                    = ()
    override def fetched: Int                     = rows.size
    override def metadataRows: Iterable[Document] = rows
  }

  test("onMetadataRows is called with the rows of the source itself, not copies") {
    val rows = (1 to 1000)
      .map(
        i => Document("id" -> i, "a" -> Document("x" -> 1, "y" -> 2))
      )
      .toVector
    val rs                       = new MongoDbResultSet(null, sourceOf(rows), 0, List("a.x", "a.y"))
    var seen: Iterable[Document] = null
    rs.onMetadataRows = passed => seen = passed
    assertEquals(rs.getMetaData.getColumnCount, 2)
    assert(seen eq rows)
    assert(seen.iterator.zip(rows.iterator).forall {
      case (a, b) => a eq b
    })
    assertEquals(rs.nestedRowCopies, 0)
  }

  test("onMetadataRows is not called before the metadata is read") {
    val rows  = Vector(Document("a" -> 1))
    val rs    = new MongoDbResultSet(null, sourceOf(rows), 0, List("a"))
    var calls = 0
    rs.onMetadataRows = _ => calls += 1
    assertEquals(calls, 0)
    rs.getMetaData
    rs.getMetaData
    assertEquals(calls, 1)
  }

  test("close releases the metadata and the current row, getMetaData after close throws") {
    val rows = Vector(Document("a" -> 1), Document("a" -> 2))
    val rs   = new MongoDbResultSet(null, sourceOf(rows), 0, List("a"))
    assertEquals(rs.getMetaData.getColumnCount, 1)
    assert(rs.holdsMetaData)
    rs.close()
    assert(!rs.holdsMetaData)
    assert(!rs.holdsRow)
    intercept[java.sql.SQLException](rs.getMetaData)
  }

  // fix round 4, M1: `rowCopies` counts every row copy made by MongoDbResultSetMetaData (test seam, like `nestedRowCopies`)
  test("the metadata reads the rows it is given without producing row copies") {
    val rows = (1 to 50)
      .map(
        i => Document("id" -> i, "a" -> Document("x" -> 1, "y" -> "s"))
      )
      .toVector
    var reads                        = 0
    val tracking: Iterable[Document] = new Iterable[Document] {
      override def iterator: Iterator[Document] = rows.iterator.map {
        d => reads += 1; d
      }
    }
    val md = new MongoDbResultSetMetaData(null, tracking, List("id", "a.x", "a.y", "*"), Array("a.x" -> Array("a", "x"), "a.y" -> Array("a", "y")))
    assert(md.getColumnCount >= 3)
    assertEquals(md.getColumnType(2), java.sql.Types.INTEGER)
    assert(reads > 0, "the metadata read the rows")
    assertEquals(md.rowCopies, 0)
  }

  // the seam is live: a row copy through NestedPath.copyWith on this thread is what rowCopies counts
  test("NestedPath.copyWith counts the row copies of the current thread") {
    val before = NestedPath.copiesOnThisThread
    val copy   = NestedPath.copyWith(Document("a" -> 1), Seq("b" -> org.mongodb.scala.bson.BsonInt32(2)))
    assertEquals(copy.get("b").map(_.asInt32().getValue), Some(2))
    assertEquals(NestedPath.copiesOnThisThread - before, 1L)
  }
}
