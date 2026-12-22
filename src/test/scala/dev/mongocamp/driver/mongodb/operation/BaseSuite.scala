package dev.mongocamp.driver.mongodb.operation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.exception.MongoCampDecodingException
import dev.mongocamp.driver.mongodb.model.Book
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.test.TestDatabase._

class BaseSuite extends BasePersonSuite {

  test("must evaluate distinct") {
    val genderList = PersonDAO.distinctResult("gender")
    assertEquals(genderList.size, 2)
  }

  test("must evaluate distinct with filter") {
    val genderList = PersonDAO.distinctResult("gender", Map("gender" -> "male"))
    assertEquals(genderList.size, 1)
  }

  object MismatchedBookDAO extends MongoDAO[Book](TestDatabase.provider, "people")

  test("find fails with MongoCampDecodingException when a document cannot be decoded") {
    val ex = intercept[MongoCampDecodingException](MismatchedBookDAO.find().resultList())
    assert(ex.getCause != null)
  }

  test("find never emits null elements") {
    assert(PersonDocumentDAO.find().resultList().forall(_ != null))
    assert(PersonDAO.find().resultList().forall(_ != null))
  }

  override def beforeAll(): Unit = BookDAO.drop().result()

}
