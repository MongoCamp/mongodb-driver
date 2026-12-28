package dev.mongocamp.driver.mongodb.pagination
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.exception.MongoCampPaginationException
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import dev.mongocamp.driver.mongodb.Sort._
import dev.mongocamp.driver.MongoImplicits
import java.util.concurrent.atomic.AtomicInteger
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.model.Sorts

class PaginationFilterSuite extends BasePersonSuite with MongoImplicits {

  test("search with rows Long MaxValue") {
    val personCollectionCount = PersonDAO.count().result().toInt
    val pagination            = MongoPaginatedFilter(PersonDAO)
    val page                  = pagination.paginate(1, Int.MaxValue)
    assertEquals(page.paginationInfo.allCount, personCollectionCount.toLong)
    assertEquals(page.databaseObjects.size, personCollectionCount)
  }

  test("support findAll") {

    val pagination = MongoPaginatedFilter(PersonDAO)

    val page = pagination.paginate(1, 10)

    val personCollectionCount = PersonDAO.count().result().toInt
    assertEquals(page.paginationInfo.allCount, personCollectionCount.toLong)
    assertEquals(pagination.countResult, personCollectionCount.toLong)

    assertEquals(page.databaseObjects.size, 10)

    assertNotEquals(page.databaseObjects.head.name, null)
    assertNotEquals(page.databaseObjects.head.name, "")

    assertNotEquals(page.databaseObjects.head._id, null)
    assertNotEquals(page.databaseObjects.head._id.toHexString, "")

  }

  test("support with Filter") {
    // #region filter-pagination
    val paginationFemale = MongoPaginatedFilter(PersonDAO, Map("gender" -> "female"), sortByKey("name"))

    val pageFemale = paginationFemale.paginate(1, 10)
    // #endregion filter-pagination

    assertEquals(paginationFemale.countResult, 98L)
    assertEquals(pageFemale.paginationInfo.pagesCount, 10L)
    assertEquals(pageFemale.paginationInfo.allCount, 98L)
    assertEquals(pageFemale.paginationInfo.page, 1L)
    assertEquals(pageFemale.paginationInfo.perPage, 10L)

    assertEquals(pageFemale.databaseObjects.size, 10)
    assertEquals(pageFemale.databaseObjects.head.name, "Adele Melton")

    val paginationMales = MongoPaginatedFilter(PersonDAO, Map("gender" -> "male"))
    val pageMale        = paginationMales.paginate(1, 10)

    assertEquals(paginationMales.countResult, 102L)
    assertEquals(pageMale.paginationInfo.pagesCount, 11L)
    assertEquals(pageMale.paginationInfo.allCount, 102L)
    assertEquals(pageMale.paginationInfo.page, 1L)
    assertEquals(pageMale.paginationInfo.perPage, 10L)

    assertEquals(pageMale.databaseObjects.size, 10)
    assertEquals(pageMale.databaseObjects.head.name, "Bowen Leon")

  }

  test("paginate with a known total count counts only once") {
    val countCalls   = new AtomicInteger(0)
    val filter: Bson = Map("gender" -> "female")
    // unique sort, so the pages do not overlap
    val sort       = Sorts.ascending("name", "_id")
    val pagination = new MongoPaginatedFilter(PersonDAO, filter, sort) {
      override def countResult: Long = {
        countCalls.incrementAndGet()
        super.countResult
      }
    }

    // #region known-count-pagination
    // count once and reuse the result for all pages
    val total = pagination.countResult
    val first = pagination.paginate(1, 10, total)
    val pages = (2L to first.paginationInfo.pagesCount).map(
      page => pagination.paginate(page.toInt, 10, total)
    )
    // #endregion known-count-pagination

    assertEquals(countCalls.get(), 1)
    val collected = (first +: pages).flatMap(_.databaseObjects).toList
    assertEquals(collected, PersonDAO.find(filter, sort).resultList())
    assertEquals(first.paginationInfo, MongoPaginatedFilter(PersonDAO, filter, sort).paginate(1, 10).paginationInfo)
  }

  test("paginate with a known total count uses the given count") {
    val info = MongoPaginatedFilter(PersonDAO).paginate(1, 10, 12345L).paginationInfo
    assertEquals(info.allCount, 12345L)
    assertEquals(info.pagesCount, 1235L)
  }

  test("paginate with a known total count validates the arguments") {
    val pagination = MongoPaginatedFilter(PersonDAO)
    intercept[MongoCampPaginationException](pagination.paginate(1, 10, -1L))
    intercept[MongoCampPaginationException](pagination.paginate(0, 10, 1L))
    intercept[MongoCampPaginationException](pagination.paginate(1, 0, 1L))
  }

}
