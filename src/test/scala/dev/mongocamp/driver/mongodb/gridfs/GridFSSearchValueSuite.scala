package dev.mongocamp.driver.mongodb.gridfs

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import java.io.ByteArrayInputStream
import org.joda.time.DateTime

class GridFSSearchValueSuite extends munit.FunSuite {

  test("find and findByMetadataValue convert date values like the DAO search") {
    val created = new DateTime(2024, 5, 17, 10, 30, 0)
    val oid     =
      ImageFilesDAO.insertOne("search-value-date.txt", new ByteArrayInputStream("x".getBytes), Map("created" -> created, "tag" -> "search-value")).result()
    try {
      assertEquals(ImageFilesDAO.findByMetadataValue("created", created).resultList().map(_.getObjectId), List(oid))
      assertEquals(ImageFilesDAO.find("metadata.created", created.toDate).resultList().map(_.getObjectId), List(oid))
      assertEquals(ImageFilesDAO.findByMetadataValue("created", java.time.Instant.ofEpochMilli(created.getMillis)).resultList().map(_.getObjectId), List(oid))
    }
    finally ImageFilesDAO.deleteOne(oid).result()
  }
}
