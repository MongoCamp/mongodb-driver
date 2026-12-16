package dev.mongocamp.driver.mongodb.bson

import better.files.Resource
import scala.io.Source

/** Created by tom on 22.01.17.
  */
class DocumentHelperSuite extends munit.FunSuite {
  test("DocumentHelper should create Document") {
    val lines    = Source.fromURL(Resource.getUrl("json/people.json")).getLines().toList
    val document = DocumentHelper.documentFromJsonString(lines.head)
    assert(document.isDefined)
  }

  // characterization test: a null exception message cannot be provoked cheaply, so this pins that invalid json is not an NPE
  test("documentFromJsonString does not throw NPE for invalid json") {
    val e = intercept[Exception](DocumentHelper.documentFromJsonString("{"))
    assert(!e.isInstanceOf[NullPointerException], String.valueOf(e))
  }
}
