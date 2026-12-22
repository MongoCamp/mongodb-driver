package dev.mongocamp.driver.mongodb.operation

import dev.mongocamp.driver.mongodb.Aggregate._
import dev.mongocamp.driver.mongodb.Aggregate.ZeroDividendStrategy
import org.bson.conversions.Bson
import org.bson.BsonDocument
import org.bson.BsonString
import org.mongodb.scala.MongoClient

class DivideProjectionSuite extends munit.FunSuite {

  private def toDocument(bson: Bson): BsonDocument = bson.toBsonDocument(classOf[BsonDocument], MongoClient.DEFAULT_CODEC_REGISTRY)

  private def condOutcome(strategy: ZeroDividendStrategy.Value) =
    toDocument(divideProjection("r", "a", "b", strategy)).getDocument("r").getArray("$cond").get(1)

  test("OutcomeDividend returns the dividend") {
    assertEquals(condOutcome(ZeroDividendStrategy.OutcomeDividend), new BsonString("$a"))
  }

  test("OutcomeDivisor still returns the dividend") {
    // OutcomeDivisor is the deprecated alias, the test pins that it still works
    assertEquals(condOutcome(ZeroDividendStrategy.OutcomeDivisor), new BsonString("$a")): @annotation.nowarn("cat=deprecation")
  }

}
