package dev.mongocamp.driver.mongodb.gridfs

import munit.FunSuite
import org.mongodb.scala.gridfs.GridFSBucket

class MetadataKeySuite extends FunSuite {

  private val base: Base = new Base {
    override protected def gridfsBucket: GridFSBucket = null
  }

  test("a key that only starts with the word metadata is still prefixed") {
    assertEquals(base.createMetadataKey("metadataX"), "metadata.metadataX")
  }

  test("an already prefixed key stays unchanged") {
    assertEquals(base.createMetadataKey("metadata.x"), "metadata.x")
  }

  test("the metadata field itself stays unchanged") {
    assertEquals(base.createMetadataKey("metadata"), "metadata")
  }

  test("a plain key is prefixed") {
    assertEquals(base.createMetadataKey("x"), "metadata.x")
  }
}
