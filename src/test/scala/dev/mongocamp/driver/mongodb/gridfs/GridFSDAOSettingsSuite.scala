package dev.mongocamp.driver.mongodb.gridfs

import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.GridFSDAO
import dev.mongocamp.driver.MongoImplicits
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
}
