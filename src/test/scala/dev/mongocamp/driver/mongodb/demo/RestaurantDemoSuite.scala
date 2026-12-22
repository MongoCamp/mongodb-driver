// Keep in sync with README.md
package dev.mongocamp.driver.mongodb.demo

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.util.Date
import org.mongodb.scala.bson.ObjectId

object RestaurantDemoDatabase {
  case class Address(street: String, building: String, zipcode: String, coord: List[Double])
  case class Grade(date: Date, grade: String, score: Int)
  case class Restaurant(
    restaurant_id: String,
    name: String,
    borough: String,
    cuisine: String,
    grades: List[Grade],
    address: Address,
    _id: ObjectId = new ObjectId()
  )

  // README: DatabaseProvider.fromPath()
  val provider: DatabaseProvider = TestDatabase.provider

  object RestaurantDAO extends MongoDAO[Restaurant](provider, "restaurants")
}

trait RestaurantDemoDatabaseFunctions {
  import RestaurantDemoDatabase._
  def findRestaurantByName(name: String): Option[Restaurant]                       = RestaurantDAO.find("name", name).resultOption()
  def restaurantsSize: Long                                                        = RestaurantDAO.count().result()
  def findAllRestaurants(filterValues: Map[String, Any] = Map()): List[Restaurant] = RestaurantDAO.find(filterValues).resultList()
}

class RestaurantDemoSuite extends munit.FunSuite with RestaurantDemoDatabaseFunctions {
  import RestaurantDemoDatabase._

  override def beforeAll(): Unit = {
    RestaurantDAO.drop().result()
    RestaurantDAO
      .insertMany(
        Seq(
          Restaurant(
            "1",
            "Dj Reynolds Pub And Restaurant",
            "Manhattan",
            "Irish",
            List(Grade(new Date(), "A", 5)),
            Address("351 W 57th", "351", "10019", List(-73.98, 40.76))
          ),
          Restaurant("2", "Trattoria", "Manhattan", "Italian", Nil, Address("1 Main St", "1", "10075", List(-73.9, 40.7)))
        )
      )
      .result()
  }

  test("find restaurant by name") {
    val restaurant = findRestaurantByName("Dj Reynolds Pub And Restaurant")
    assert(restaurant.isDefined)
    assertEquals(restaurant.get.borough, "Manhattan")
  }

  test("count and filter") {
    assertEquals(restaurantsSize, 2L)
    assertEquals(findAllRestaurants(Map("address.zipcode" -> "10075", "cuisine" -> "Italian")).map(_.name), List("Trattoria"))
  }
}
