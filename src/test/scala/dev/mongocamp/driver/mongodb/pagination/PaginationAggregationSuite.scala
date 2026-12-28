package dev.mongocamp.driver.mongodb.pagination

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.exception.MongoCampPaginationException
import dev.mongocamp.driver.mongodb.model.Person
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import dev.mongocamp.driver.mongodb.Aggregate._
import java.util.concurrent.atomic.AtomicInteger
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bson.Document
import org.mongodb.scala.model.Aggregates.filter
import org.mongodb.scala.model.Aggregates.group
import org.mongodb.scala.model.Aggregates.sort
import org.mongodb.scala.model.Filters.and
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Sorts

class PaginationAggregationSuite extends BasePersonSuite {

  val filterCondition: Bson = and(equal("gender", "female"), notNullFilter("balance"))

  val filterStage: Bson = filter(filterCondition)

  // derived from the fixture, not hardcoded
  lazy val filteredCount: Long = PersonDAO.count(filterCondition).result()

  val groupStage: Bson = group(Map("age" -> "$age"), sumField("balance"), firstField("age"))

  val sortStage: Bson = sort(sortByKey("age"))

  test("support aggregation filter") {

    // #region aggregation-pagination
    val pipeline = List(filterStage, sortStage)

    val pagination = MongoPaginatedAggregation(PersonDAO.Raw, pipeline, allowDiskUse = true)

    val page = pagination.paginate(1, 10)
    // #endregion aggregation-pagination

    assert(filteredCount > 10L)
    assertEquals(pagination.countResult, filteredCount)

    assertEquals(page.paginationInfo.allCount, filteredCount)

    assertEquals(page.paginationInfo.pagesCount, (filteredCount + 9) / 10)

    assertEquals(page.databaseObjects.size, 10)
  }

  test("support aggregation filter and group") {
    // #agg_execute
    val pipeline = List(filterStage, groupStage, sortStage)

    val pagination = MongoPaginatedAggregation(PersonDAO, pipeline, allowDiskUse = true)

    val page = pagination.paginate(1, 10)

    assertEquals(pagination.countResult, 21L)

    assertEquals(page.paginationInfo.allCount, 21L)

    assertEquals(page.paginationInfo.pagesCount, 3L)

    assertEquals(page.databaseObjects.size, 10)

    // #agg_convert
    val list: List[Map[String, Any]] = page.databaseObjects.map(
      d => BsonConverter.asMap(d)
    )
    // #agg_convert
    list.foreach(
      m => println(m("age").toString + " -> " + m("balance"))
    )

    assertEquals(list.head("age"), 20)
    assertEquals(list.head("balance"), 8333.0)
  }

  test("paginate aggregation with a known total count counts only once") {
    val countCalls = new AtomicInteger(0)
    // unique sort, so the pages do not overlap
    val pipeline   = List(filterStage, sort(Sorts.ascending("age", "_id")))
    val pagination = new MongoPaginatedAggregation[Person](PersonDAO, pipeline, allowDiskUse = true) {
      override def countResult: Long = {
        countCalls.incrementAndGet()
        super.countResult
      }
    }

    val total = pagination.countResult
    val first = pagination.paginate(1, 10, total)
    val pages = (2L to first.paginationInfo.pagesCount).map(
      page => pagination.paginate(page.toInt, 10, total)
    )

    assertEquals(countCalls.get(), 1)
    val collected = (first +: pages).flatMap(_.databaseObjects).toList
    assertEquals(collected, PersonDAO.Raw.findAggregated(pipeline, allowDiskUse = true).resultList())
    assertEquals(first.paginationInfo, MongoPaginatedAggregation(PersonDAO, pipeline, allowDiskUse = true).paginate(1, 10).paginationInfo)
  }

  test("paginate aggregation with a known total count uses the given count") {
    val info = MongoPaginatedAggregation(PersonDAO, List(filterStage)).paginate(1, 10, 12345L).paginationInfo
    assertEquals(info.allCount, 12345L)
    assertEquals(info.pagesCount, 1235L)
  }

  test("paginate aggregation with a known total count validates the arguments") {
    val pagination = MongoPaginatedAggregation(PersonDAO, List(filterStage))
    intercept[MongoCampPaginationException](pagination.paginate(1, 10, -1L))
    intercept[MongoCampPaginationException](pagination.paginate(0, 10, 1L))
    intercept[MongoCampPaginationException](pagination.paginate(1, 0, 1L))
  }

  test("aggregation with empty response") {
    val pipeline = List(filter(and(equal("unknown", "filter"))), groupStage, sortStage)

    val pagination = MongoPaginatedAggregation(PersonDAO, pipeline, allowDiskUse = true)

    val page = pagination.paginate(1, 10)

    assertEquals(pagination.countResult, 0L)

    assertEquals(page.paginationInfo.allCount, 0L)

    assertEquals(page.paginationInfo.pagesCount, 0L)

    assertEquals(page.databaseObjects.size, 0)
  }

  // characterization
  test("countResult returns 0 for pipeline without matches") {
    val pagination = MongoPaginatedAggregation(PersonDAO, List(filter(equal("name", "no-such-person"))))
    assertEquals(pagination.countResult, 0L)
  }

  // characterization
  test("countResult equals paginate total for the full collection") {
    val pagination = MongoPaginatedAggregation(PersonDAO, List[Bson]())
    val total      = PersonDAO.count().result()
    assert(total > 0L)
    assertEquals(pagination.countResult, total)
    assertEquals(pagination.paginate(1, 10).paginationInfo.allCount, total)
  }

  // characterization
  test("paginate with page beyond last returns empty list and correct total") {
    val pagination = MongoPaginatedAggregation(PersonDAO, List(filterStage))
    val page       = pagination.paginate(1000, 10)
    assertEquals(page.databaseObjects.size, 0)
    assertEquals(page.paginationInfo.allCount, filteredCount)
    assertEquals(pagination.countResult, filteredCount)
  }

  test("countResult pipeline ends with $count and has no $facet") {
    val pipeline = MongoPaginatedAggregation(PersonDAO, List(filterStage)).countPipeline
    val stages   = pipeline.map(_.toBsonDocument)
    assert(stages.last.containsKey("$count"), stages.last.toJson)
    assert(!stages.exists(_.containsKey("$facet")), stages.toString)
  }

  test("paginate a page that is bigger than 16 MB in total") {
    object LargePagesDAO extends MongoDAO[Document](provider, "pagination-large-pages")
    val text = "x" * (1024 * 1024)
    LargePagesDAO.drop().result()
    try {
      LargePagesDAO
        .insertMany(
          (1 to 20).map(
            i => Document("index" -> i, "text" -> text)
          )
        )
        .result()
      val pagination = MongoPaginatedAggregation(LargePagesDAO, List(sort(sortByKey("index"))), allowDiskUse = true)
      val page       = pagination.paginate(1, 20)
      assertEquals(page.databaseObjects.size, 20)
      assertEquals(page.databaseObjects.map(_.get("index").get.asInt32().getValue), (1 to 20).toList)
      assertEquals(page.paginationInfo.allCount, 20L)
      assertEquals(page.paginationInfo.pagesCount, 1L)
      val second = pagination.paginate(2, 15)
      assertEquals(second.databaseObjects.size, 5)
      assertEquals(second.paginationInfo.allCount, 20L)
    }
    finally
      LargePagesDAO.drop().result()
  }

}
