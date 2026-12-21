package dev.mongocamp.driver.mongodb.dao

import dev.mongocamp.driver.MongoImplicits
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.database.Secret
import dev.mongocamp.driver.mongodb.model.Person
import dev.mongocamp.driver.mongodb.test.TestDatabase.PersonDAO
import java.util.concurrent.TimeUnit
import org.mongodb.scala.Document
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.Duration

class PersonDAOSuite extends BasePersonSuite with MongoImplicits {

  test("DAO keeps working after provider.closeClient()") {
    val p = DatabaseProvider(MongoConfig.fromPath("unit.test.mongo"))
    object Dao extends MongoDAO[Document](p, "dao_reconnect_test")
    try {
      Dao.insertOne(Document("a" -> 1)).result()
      p.closeClient()
      assertEquals(Dao.count().result(), 1L)
    }
    finally {
      Dao.drop().result()
      p.closeClient()
    }
  }

  test("support count") {
    val count: Long = PersonDAO.count().result()
    assertEquals(count, 200L)
  }

  test("support columnNames") {
    val columnNames = PersonDAO.columnNames(200)
    assertEquals(columnNames.size, 20)
  }

  test("columnNames of an empty collection is empty") {
    val dao = new MongoDAO[Document](dev.mongocamp.driver.mongodb.test.TestDatabase.provider, "empty_cols_test") {}
    dao.drop().result()
    try assertEquals(dao.columnNames(), List.empty[String])
    finally dao.drop().result()
  }

  test("support results") {
    val seq: Seq[Person] = PersonDAO.find().resultList()
    assertEquals(seq.size, 200)
  }

  test("support resultList") {
    val list: List[Person] = PersonDAO.find().resultList()
    assertEquals(list.size, 200)
  }

  test("support resultList with id") {
    val option: Option[Person] = PersonDAO.find("id", 42).resultOption()
    assert(option.isDefined)
  }

  test("support asFuture") {
    val future: Future[Seq[Person]] = PersonDAO.find().asFuture()
    val mapped: Future[Seq[String]] = future.map(
      personSeq =>
        personSeq.map(
          p => p.name
        )
    )
    val names: Seq[String] = Await.result(mapped, Duration(10, TimeUnit.SECONDS))
    assertEquals(names.size, 200)
  }

  test("MongoDAO.toString does not contain the provider config") {
    val provider = DatabaseProvider(MongoConfig("db", password = Some(Secret("s3cret-pw"))))
    object SecretDao extends MongoDAO[Document](provider, "secret")
    assert(!SecretDao.toString.contains("s3cret-pw"))
    assert(!SecretDao.toString.contains("MongoConfig"))
    assertEquals(SecretDao.toString, "db:secret")
  }
}
