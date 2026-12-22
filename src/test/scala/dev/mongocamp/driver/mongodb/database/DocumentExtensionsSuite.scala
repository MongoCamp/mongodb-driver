package dev.mongocamp.driver.mongodb.database

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.test.TestDatabase.PersonDAO
import org.mongodb.scala.Document

class DocumentExtensionsSuite extends BasePersonSuite {

  test("Document should be converted to plain scala map") {
    // #region document-extensions
    val document: Document = PersonDAO.Raw.find(Map("id" -> 11)).result()

    val map: Map[String, Any] = document.asPlainMap
    assertEquals(map("id"), 11)
    // #endregion document-extensions

    val tags = map("tags").asInstanceOf[List[String]]
    assertEquals(tags.size, 7)

    assertEquals(tags.head, "occaecat")
  }

  test("non numeric string gives 0") {
    val document = Document("a" -> "abc", "b" -> "42")
    assertEquals(document.getLongValue("a"), 0L)
    assertEquals(document.getDoubleValue("a"), 0.0)
    assertEquals(document.getIntValue("a"), 0)
    assertEquals(document.getLongValue("b"), 42L)
  }

}
