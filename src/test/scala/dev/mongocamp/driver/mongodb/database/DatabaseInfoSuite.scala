package dev.mongocamp.driver.mongodb.database

import munit.FunSuite
import org.mongodb.scala.Document

class DatabaseInfoSuite extends FunSuite {

  test("DatabaseInfo without sizeOnDisk and empty") {
    val info = DatabaseInfo(Document("name" -> "x"))
    assertEquals(info.name, "x")
    assertEquals(info.sizeOnDisk, 0.0)
    assertEquals(info.empty, false)
  }

}
