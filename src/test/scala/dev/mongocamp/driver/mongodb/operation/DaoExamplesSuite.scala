package dev.mongocamp.driver.mongodb.operation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.model.Person
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import dev.mongocamp.driver.mongodb.Filter._
import dev.mongocamp.driver.mongodb.Sort._
import org.mongodb.scala.model.Aggregates
import org.mongodb.scala.model.Filters

class DaoExamplesSuite extends BasePersonSuite {

  test("dao usage") {
    // #region dao-usage
    val size: Long              = PersonDAO.count().result()
    val all: List[Person]       = PersonDAO.find().resultList()
    val byField: Option[Person] = PersonDAO.find("id", 42).resultOption()
    // #endregion dao-usage
    assertEquals(size, 200L)
    assertEquals(all.size, 200)
    assert(byField.isDefined)
  }

  test("base functions") {
    // #region dao-base-count-filter
    val females: Long = PersonDAO.count(Map("gender" -> "female")).result()
    // #endregion dao-base-count-filter
    assertEquals(females, 98L)
    // #region dao-base-column-names
    val columns: List[String] = PersonDAO.columnNames(sampleSize = 200)
    // #endregion dao-base-column-names
    assertEquals(columns.size, 20)
    // #region dao-base-index
    val indexName: String = PersonDAO.createUniqueIndexForField("guid").result()
    val hasIndex: Boolean = PersonDAO.hasIndexForField("guid")
    PersonDAO.dropIndexForName(indexName).result()
    // #endregion dao-base-index
    assert(hasIndex)
    // #region dao-base-status
    val status = PersonDAO.collectionStatus.result()
    // #endregion dao-base-status
    assertEquals(status.count, 200L)
  }

  test("search functions") {
    // #region search-find
    val females   = PersonDAO.find(Map("gender" -> "female"), sortByKey("name")).resultList()
    val firstFive = PersonDAO.find(Map("gender" -> "male"), sortByKey("name"), limit = 5).resultList()
    // #endregion search-find
    assertEquals(females.size, 98)
    assertEquals(firstFive.size, 5)

    // #region search-find-by-id
    val first: Person        = PersonDAO.find().resultList().head
    val byId: Option[Person] = PersonDAO.findById(first._id).resultOption()
    // #endregion search-find-by-id
    assertEquals(byId, Some(first))

    // #region search-distinct
    val genders: Seq[String] = PersonDAO.distinctResult[String]("gender")
    // #endregion search-distinct
    assertEquals(genders.size, 2)

    // #region search-aggregated
    val pipeline                    = Seq(Aggregates.`match`(Filters.equal("gender", "female")), Aggregates.sort(sortByKey("name")))
    val sortedFemales: List[Person] = PersonDAO.findAggregated(pipeline).resultList()
    // #endregion search-aggregated
    assertEquals(sortedFemales.size, 98)

    // #region search-filter-helpers
    val byIds  = PersonDAO.find(valueFilter("id", List(11, 12, 13))).resultList()
    val tagged = PersonDAO.find(notNullFilter("tags")).resultList()
    // #endregion search-filter-helpers
    assertEquals(byIds.size, 3)
    assert(tagged.nonEmpty)
  }
}
