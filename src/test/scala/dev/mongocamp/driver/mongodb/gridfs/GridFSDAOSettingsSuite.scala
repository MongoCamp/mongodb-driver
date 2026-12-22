package dev.mongocamp.driver.mongodb.gridfs

import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.GridFSDAO
import dev.mongocamp.driver.MongoImplicits
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.mongodb.scala.ReadConcern
import org.mongodb.scala.ReadPreference
import org.mongodb.scala.WriteConcern
import scala.concurrent.duration._

class GridFSDAOSettingsSuite extends munit.FunSuite with MongoImplicits {

  override def munitTimeout: Duration = 60.seconds

  private def newProvider(): DatabaseProvider = DatabaseProvider(MongoConfig.fromPath("unit.test.mongo"))

  test("with* methods compose and keep earlier settings") {
    val p = newProvider()
    try {
      val dao = new GridFSDAO(p, "settings_compose_test") {}
      dao.withChunkSizeBytes(4096)
      dao.withReadPreference(ReadPreference.secondaryPreferred())
      dao.withWriteConcern(WriteConcern.MAJORITY)
      dao.withReadConcern(ReadConcern.MAJORITY)
      assertEquals(dao.chunkSizeBytes, 4096)
      assertEquals(dao.readPreference, ReadPreference.secondaryPreferred())
      assertEquals(dao.writeConcern, WriteConcern.MAJORITY)
      assertEquals(dao.readConcern, ReadConcern.MAJORITY)
    }
    finally p.closeClient()
  }

  test("GridFSDAO keeps working and keeps its settings after provider.closeClient()") {
    val p = newProvider()
    try {
      val dao = new GridFSDAO(p, "settings_reconnect_test") {}
      dao.withChunkSizeBytes(4096)
      try {
        val first = dao.insertOne("a.txt", new ByteArrayInputStream("before".getBytes)).result()
        p.closeClient()
        val second = dao.insertOne("b.txt", new ByteArrayInputStream("after".getBytes)).result()
        val out    = new ByteArrayOutputStream()
        dao.downloadStreamResult(second, out)
        assertEquals(out.toString, "after")
        assert(first != second)
        assertEquals(dao.chunkSizeBytes, 4096)
      }
      finally dao.drop().result(60)
    }
    finally p.closeClient()
  }

  test("toString shows the database the provider currently uses") {
    val p = newProvider()
    try {
      val dao    = new GridFSDAO(p, "settings_tostring_test") {}
      val before = p.DefaultDatabaseName
      try {
        p.setDefaultDatabaseName("gridfs_tostring_other")
        assert(dao.toString.startsWith("gridfs_tostring_other:settings_tostring_test@"), dao.toString)
      }
      finally p.setDefaultDatabaseName(before)
    }
    finally p.closeClient()
  }

  test("uploads use the chunk size configured on the DAO") {
    val p = newProvider()
    try {
      val dao = new GridFSDAO(p, "settings_chunk_upload_test") {}
      dao.withChunkSizeBytes(1024)
      try {
        val id   = dao.insertOne("chunk.bin", new ByteArrayInputStream(new Array[Byte](5000))).result()
        val file = dao.findById(id).result()
        assertEquals(file.getChunkSize, 1024)
        val explicit = dao.insertOne("chunk2.bin", new ByteArrayInputStream(new Array[Byte](5000)), chunkSizeBytes = 2048).result()
        assertEquals(dao.findById(explicit).result().getChunkSize, 2048)
      }
      finally dao.drop().result(60)
    }
    finally p.closeClient()
  }
}
