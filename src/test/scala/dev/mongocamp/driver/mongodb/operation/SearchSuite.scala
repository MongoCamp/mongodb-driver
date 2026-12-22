package dev.mongocamp.driver.mongodb.operation
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.model.Person
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.driver.mongodb.Sort._
import dev.mongocamp.driver.MongoImplicits

class SearchSuite extends BasePersonSuite with MongoImplicits {

  private object LimitDao extends MongoDAO[org.mongodb.scala.Document](provider, "search-limit-test")

  test("find with limit Int.MaxValue returns all, limit 2 returns 2, with skip (characterization)") {
    LimitDao.drop().result()
    try {
      LimitDao
        .insertMany(
          (1 to 5).map(
            i => org.mongodb.scala.Document("_id" -> i)
          )
        )
        .result()
      val byId = org.mongodb.scala.Document("_id" -> 1)
      assertEquals(LimitDao.find(sort = byId, limit = Int.MaxValue).resultList().size, 5)
      assertEquals(LimitDao.find(sort = byId, limit = 0).resultList().size, 5)
      assertEquals(LimitDao.find(sort = byId, limit = 2).resultList().size, 2)
      assertEquals(LimitDao.find(sort = byId, limit = 2, skip = 1).resultList().size, 2)
      assertEquals(LimitDao.find(sort = byId, limit = Int.MaxValue, skip = 3).resultList().size, 2)
      val session = provider.client.startSession().result()
      try {
        val d = org.mongodb.scala.Document()
        assertEquals(LimitDao.find(session, d, byId, d, Int.MaxValue, 0).resultList().size, 5)
        assertEquals(LimitDao.find(session, d, byId, d, 2, 0).resultList().size, 2)
        assertEquals(LimitDao.find(session, d, byId, d, 2, 1).resultList().size, 2)
        assertEquals(LimitDao.find(session, d, byId, d, Int.MaxValue, 3).resultList().size, 2)
      }
      finally session.close()
    }
    finally LimitDao.drop().result()
  }

  test("support findAll") {
    val findAllResult: List[Person] = PersonDAO.find().resultList()
    assertEquals(findAllResult.size, PersonDAO.count().result().toInt)
    assert(findAllResult.head.name != null)
    assert(findAllResult.head.name != "")
    assert(findAllResult.head._id.toString != null)
    assert(findAllResult.head._id.toString != "")
  }

  test("support findOneById") {
    val findAllResult: List[Person]       = PersonDAO.find().resultList()
    val findOneByIdResult: Option[Person] = PersonDAO.findById(findAllResult.head._id).resultOption()
    assert(findOneByIdResult.isDefined)
    assertEquals(findOneByIdResult.get, findAllResult.head)
  }

  test("support findOne with Filter") {
    val findOneResult = PersonDAO.find(Map("id" -> 11)).resultOption()
    assert(findOneResult.isDefined)
    assertEquals(findOneResult.get.name, "Dyer Mayer")
    assertEquals(PersonDAO.find(Map("id" -> 125)).result().name, "Gaines Valentine")
  }

  test("support findOne with field name and value") {
    val findOneResult = PersonDAO.find("id", 11).resultOption()
    assert(findOneResult.isDefined)
    assertEquals(findOneResult.get.name, "Dyer Mayer")
    assertEquals(PersonDAO.find("name", "Gaines Valentine").result().name, "Gaines Valentine")
  }

  test("support many with Filter") {
    val females = PersonDAO.find(Map("gender" -> "female"), sortByKey("name")).resultList()
    assertEquals(females.size, 98)
    val males = PersonDAO.find(Map("gender" -> "male")).resultList()
    assertEquals(males.size, 102)
  }

}
