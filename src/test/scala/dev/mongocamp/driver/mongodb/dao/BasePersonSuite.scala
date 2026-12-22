package dev.mongocamp.driver.mongodb.dao

import better.files.Resource
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import scala.concurrent.duration._

abstract class BasePersonSuite extends munit.FunSuite {

  // a slow test server (e.g. a Docker VM) must not fail a test or the setup by a timeout
  override val munitTimeout: Duration      = 5.minutes
  private val setupMaxWait: FiniteDuration = 5.minutes

  override def beforeAll(): Unit = {
    PersonDAO.drop().result(setupMaxWait)
    PersonDAO.importJsonFile(Resource.getUrl("json/people.json")).result(setupMaxWait)
  }

}
