package dev.mongocamp.driver

import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.pagination.MongoPagination
import dev.mongocamp.driver.mongodb.pagination.PaginationInfo
import dev.mongocamp.driver.mongodb.pagination.PaginationResult
import org.mongodb.scala.Observable
import scala.concurrent.duration._

// lives outside of dev.mongocamp.driver.mongodb to make sure the methods are public, no server needed
class PublicApiSuite extends munit.FunSuite {

  test("databaseProvider and closeForever are usable from outside of the driver package") {
    val first  = DatabaseProvider(MongoConfig("public_api_test"))
    val second = DatabaseProvider(MongoConfig("public_api_test", port = 27018))
    try {
      val firstDao  = first.dao("people")
      val secondDao = second.dao("people")
      assert(firstDao.databaseProvider eq first)
      assert(secondDao.databaseProvider eq second)
    }
    finally {
      first.closeForever()
      second.closeForever()
    }
  }

  test("a MongoPagination without support for a known count falls back to its own count") {
    // implements only the members that existed before the overload with the known count
    val pagination = new MongoPagination[String] {
      override def paginate(page: Int, rows: Int): PaginationResult[String] = PaginationResult(List("a"), PaginationInfo(countResult, rows, page, 1))
      override def countResult: Long                                        = 1L
      override def maxWait: Duration                                        = 1.second
      override protected def cursor(rows: Int): Observable[String]          = Observable(List("a"))
    }
    assertEquals(pagination.paginate(1, 10, 99L), pagination.paginate(1, 10))
  }

}
