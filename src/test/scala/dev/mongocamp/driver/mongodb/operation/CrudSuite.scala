package dev.mongocamp.driver.mongodb.operation

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.model.CodecTest
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.BulkWriteOptions
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.ReplaceOptions
import org.mongodb.scala.model.Updates._
import org.mongodb.scala.result.DeleteResult
import org.mongodb.scala.Document
import org.mongodb.scala.Observer
import scala.concurrent.duration._
import scala.concurrent.Await
import scala.concurrent.Promise

object CrudSuite {
  val conversions = new java.util.concurrent.atomic.AtomicInteger(0)

  // every conversion of a value to a Document iterates the tags once
  class CountingTags(values: List[String]) extends Iterable[String] {
    override def iterator: Iterator[String] = {
      conversions.incrementAndGet()
      values.iterator
    }
  }

  case class CountedValue(_id: Int, tags: Iterable[String])
}

class CrudSuite extends BasePersonSuite with LazyLogging {

  private object DryDao extends MongoDAO[Document](provider, "crud-dry-test") with CrudObserver[Document]

  private object CountedDao extends MongoDAO[CrudSuite.CountedValue](provider, "crud-counted-test")

  private def withDryDao(body: => Unit): Unit = {
    DryDao.drop().result()
    try body
    finally DryDao.drop().result()
  }

  test("replaceOne without _id fails with IllegalArgumentException") {
    intercept[IllegalArgumentException](DryDao.replaceOne(Document("a" -> 1)))
    intercept[IllegalArgumentException](DryDao.replaceOne(Document("a" -> 1), ReplaceOptions().upsert(false)))
  }

  test("replaceOne(value) converts the value once") {
    CountedDao.drop().result()
    try {
      CountedDao.insertOne(CrudSuite.CountedValue(1, List("a"))).result()
      CrudSuite.conversions.set(0)
      val value = CrudSuite.CountedValue(1, new CrudSuite.CountingTags(List("b")))
      CountedDao.replaceOne(value).result()
      assertEquals(CrudSuite.conversions.get(), 1)
      CrudSuite.conversions.set(0)
      CountedDao.replaceOne(value, ReplaceOptions().upsert(false)).result()
      assertEquals(CrudSuite.conversions.get(), 1)
    }
    finally CountedDao.drop().result()
  }

  test("deleteOne(value) without _id fails with IllegalArgumentException") {
    intercept[IllegalArgumentException](DryDao.deleteOne(Document("a" -> 1)))
  }

  test("deleteValue(value) without _id fails with IllegalArgumentException (characterization)") {
    intercept[IllegalArgumentException](DryDao.deleteValue(Document("a" -> 1)))
  }

  test("bulkWriteMany ordered=false inserts all valid documents (characterization)") {
    withDryDao {
      val docs = (1 to 5).map(
        i => Document("_id" -> i, "a" -> i)
      )
      val result = DryDao.bulkWriteMany(docs, ordered = false).result()
      assertEquals(result.getInsertedCount, 5)
      assertEquals(DryDao.count().result(), 5L)
      DryDao.drop().result()
      val result2 = DryDao.bulkWriteMany(docs, BulkWriteOptions().ordered(false)).result()
      assertEquals(result2.getInsertedCount, 5)
    }
  }

  test("deleteValue deletes by _id (characterization)") {
    withDryDao {
      val docs = (1 to 3).map(
        i => Document("_id" -> i)
      )
      DryDao.insertMany(docs).result()
      val promise = Promise[Long]()
      DryDao.deleteValue(
        docs.head,
        new Observer[DeleteResult] {
          override def onNext(r: DeleteResult): Unit = promise.success(r.getDeletedCount)
          override def onError(e: Throwable): Unit   = promise.tryFailure(e)
          override def onComplete(): Unit            = ()
        }
      )
      assertEquals(Await.result(promise.future, 10.seconds), 1L)
      assertEquals(DryDao.count().result(), 2L)
    }
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    CodecDao.drop().result()
  }

  test("create Document") {
    CodecDao.insertOne(CodecTest()).result()
    val list: List[CodecTest] = CodecDao.find().resultList()
    assertEquals(list.size, 1)
  }

  test("update Document") {
    var list: List[CodecTest] = CodecDao.find().resultList()
    var codec                 = list.head
    assertEquals(codec.id, 1L)
    CodecDao.updateOne(Map("id" -> 1), set("id", 2)).result()
    list = CodecDao.find().resultList()
    codec = list.head
    assertEquals(codec.id, 2L)
  }

  test("replace Document") {
    var list: List[CodecTest] = CodecDao.find().resultList()
    var codec                 = list.head
    assertEquals(codec.id, 2L)
    CodecDao.replaceOne(codec.copy(id = 1)).result()
    list = CodecDao.find().resultList()
    codec = list.head
    assertEquals(codec.id, 1L)
  }

  test("delete Document") {
    val hexString = CodecDao.find().result()._id.toHexString
    assert(hexString != null)
    assert(hexString != "")

    val result: DeleteResult = CodecDao.deleteOne(equal(DatabaseProvider.ObjectIdKey, new ObjectId(hexString))).result()

    assert(result.wasAcknowledged())
    assertEquals(result.getDeletedCount, 1L)

    val list: List[CodecTest] = CodecDao.find().resultList()
    assertEquals(list.size, 0)
  }

}
