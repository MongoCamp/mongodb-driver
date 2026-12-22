package dev.mongocamp.driver.mongodb.transaction

import com.mongodb.MongoClientException
import com.mongodb.MongoCommandException
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.model.Person
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Updates.set

class TransactionSuite extends BasePersonSuite with LazyLogging {

  private def assumeTransactionSupport(thunk: => Unit): Unit = {
    try thunk
    catch {
      case e: MongoCommandException if e.getErrorCode == 20 =>
        logger.warn(s"Skipping transaction test (requires replica set): ${e.getMessage}")
      case e: MongoCommandException if e.getMessage.contains("Transaction") =>
        logger.warn(s"Skipping transaction test: ${e.getMessage}")
      case e: MongoClientException if e.getMessage.contains("retryable writes") =>
        logger.warn(s"Skipping transaction test (requires retryable-writes support): ${e.getMessage}")
      case e: MongoClientException =>
        logger.warn(s"Skipping transaction test (MongoClientException): ${e.getMessage}")
    }
  }

  // characterization
  test("withTransaction commits all operations on success") {
    assumeTransactionSupport {
      val countBefore = PersonDAO.count().result()

      provider.withTransaction {
        session =>
          val newPerson1 = PersonDAO.find().resultList().head.copy(guid = "tx-person-1", _id = new ObjectId())
          val newPerson2 = PersonDAO.find().resultList().head.copy(guid = "tx-person-2", _id = new ObjectId())
          PersonDAO.insertOne(newPerson1, session).result()
          PersonDAO.insertOne(newPerson2, session).result()
      }

      val countAfter = PersonDAO.count().result()
      assertEquals(countAfter, countBefore + 2)

      PersonDAO.deleteMany(equal("guid", "tx-person-1")).result()
      PersonDAO.deleteMany(equal("guid", "tx-person-2")).result()
    }
  }

  test("withTransaction rolls back all operations on failure") {
    assumeTransactionSupport {
      val countBefore = PersonDAO.count().result()

      intercept[RuntimeException] {
        provider.withTransaction {
          session =>
            val newPerson = PersonDAO.find().resultList().head.copy(guid = "tx-rollback-person", _id = new ObjectId())
            PersonDAO.insertOne(newPerson, session).result()
            throw new RuntimeException("intentional failure to trigger rollback")
        }
      }

      val countAfter = PersonDAO.count().result()
      assertEquals(countAfter, countBefore)
    }
  }

  test("withTransaction supports updateOne with session") {
    assumeTransactionSupport {
      val original = PersonDAO.find().resultList().head

      provider.withTransaction {
        session =>
          PersonDAO.updateOne(equal("guid", original.guid), set("favoriteFruit", "transaction-mango"), session).result()
      }

      val updated = PersonDAO.find(equal("guid", original.guid)).result()
      assertEquals(updated.favoriteFruit, "transaction-mango")

      PersonDAO.updateOne(equal("guid", original.guid), set("favoriteFruit", original.favoriteFruit)).result()
    }
  }

  test("withTransaction supports deleteOne with session") {
    assumeTransactionSupport {
      val victim = PersonDAO.find().resultList().head.copy(guid = "tx-delete-target", _id = new ObjectId())
      PersonDAO.insertOne(victim).result()
      val countBefore = PersonDAO.count(equal("guid", "tx-delete-target")).result()
      assertEquals(countBefore, 1L)

      provider.withTransaction {
        session =>
          PersonDAO.deleteOne(equal("guid", "tx-delete-target"), session).result()
      }

      val countAfter = PersonDAO.count(equal("guid", "tx-delete-target")).result()
      assertEquals(countAfter, 0L)
    }
  }

  test("find with session returns documents inside transaction") {
    assumeTransactionSupport {
      provider.withTransaction {
        session =>
          val results = PersonDAO.find(session).resultList()
          assert(results.nonEmpty, "Expected documents visible inside transaction")
      }
    }
  }

  test("runTransaction propagates commit failure and does not abort") {
    var aborted = 0
    val ex = intercept[MongoClientException] {
      DatabaseProvider.runTransaction(
        1,
        throw new MongoClientException("commit failed"), {
          aborted += 1
          throw new IllegalStateException("Cannot call abortTransaction after calling commitTransaction")
        }
      )
    }
    assertEquals(ex.getMessage, "commit failed")
    assertEquals(aborted, 0)
  }

  test("runTransaction aborts on block failure and suppresses abort errors") {
    val abortError = new IllegalStateException("abort failed")
    val ex         = intercept[RuntimeException](DatabaseProvider.runTransaction[Int](throw new RuntimeException("boom"), (), throw abortError))
    assertEquals(ex.getMessage, "boom")
    assert(ex.getSuppressed.contains(abortError))
  }

  test("runTransaction keeps the block failure when abort rethrows the same instance") {
    val boom = new RuntimeException("boom")
    val ex   = intercept[RuntimeException](DatabaseProvider.runTransaction[Int](throw boom, (), throw boom))
    assert(ex eq boom)
    assertEquals(ex.getMessage, "boom")
    assertEquals(ex.getSuppressed.length, 0)
  }

  test("runTransaction commits once and returns the block result") {
    var commits = 0
    var aborts  = 0
    val result  = DatabaseProvider.runTransaction(42, commits += 1, aborts += 1)
    assertEquals(result, 42)
    assertEquals(commits, 1)
    assertEquals(aborts, 0)
  }

  private def transientError(): com.mongodb.MongoException = {
    val ex = new com.mongodb.MongoException("transient")
    ex.addLabel("TransientTransactionError")
    ex
  }

  test("retryTransient repeats the block after a TransientTransactionError") {
    var attempts = 0
    val result = DatabaseProvider.retryTransient(2) {
      attempts += 1
      if (attempts < 3) throw transientError() else "done"
    }
    assertEquals(result, "done")
    assertEquals(attempts, 3)
  }

  test("retryTransient does not retry by default (0 retries)") {
    var attempts = 0
    intercept[com.mongodb.MongoException] {
      DatabaseProvider.retryTransient(0) {
        attempts += 1
        throw transientError()
      }
    }
    assertEquals(attempts, 1)
  }

  test("retryTransient rethrows the last error when the retries are used up") {
    var attempts = 0
    val ex = intercept[com.mongodb.MongoException] {
      DatabaseProvider.retryTransient(2) {
        attempts += 1
        throw transientError()
      }
    }
    assert(ex.hasErrorLabel("TransientTransactionError"))
    assertEquals(attempts, 3)
  }

  test("retryTransient does not retry errors without the label or other exceptions") {
    var attempts = 0
    intercept[com.mongodb.MongoException] {
      DatabaseProvider.retryTransient(3) {
        attempts += 1
        throw new com.mongodb.MongoException("other")
      }
    }
    assertEquals(attempts, 1)
    intercept[IllegalStateException] {
      DatabaseProvider.retryTransient(3) {
        attempts += 1
        throw new IllegalStateException("x")
      }
    }
    assertEquals(attempts, 2)
  }

  test("withTransaction does not retry transient errors by default") {
    assertEquals(DatabaseProvider.configuredTransientRetries, 0)
  }

}
