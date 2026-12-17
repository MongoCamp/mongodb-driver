package dev.mongocamp.driver.mongodb.server

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import org.mongodb.scala.Document

class LocalServerSuite extends munit.FunSuite {

  private def freePort: Int = {
    val socket = new java.net.ServerSocket(0)
    try socket.getLocalPort
    finally socket.close()
  }

  private def h2Files(path: String): List[String] = List(path, path + ".mv.db", path + ".trace.db")

  private def assertDatabaseFileExists(path: String): Unit = {
    assert(File(path).exists || File(path + ".mv.db").exists, s"H2 database file $path (or $path.mv.db) must exist")
  }

  private def assertNoH2Files(path: String): Unit =
    h2Files(path).foreach(file => assert(!File(file).exists, s"$file must not exist"))

  test("shutdown deletes the generated temporary H2 file") {
    val server = LocalServer(ServerConfig(port = freePort, backend = ServerBackend.H2, h2BackendConfig = Some(H2BackendConfig(inMemory = false))))
    val path   = server.h2FilePath
    try {
      assertDatabaseFileExists(path)
    }
    finally {
      server.shutdown()
    }
    assertNoH2Files(path)
    server.shutdown()
  }

  test("shutdown keeps an explicitly configured H2 path") {
    val dir    = File.newTemporaryDirectory("local-server-suite")
    val path   = (dir / "explicit").path.toString
    val server = LocalServer(ServerConfig(port = freePort, backend = ServerBackend.H2, h2BackendConfig = Some(H2BackendConfig(inMemory = false, path = Some(path)))))
    try {
      assertEquals(server.h2FilePath, path)
    }
    finally {
      server.shutdown()
    }
    try assertDatabaseFileExists(path)
    finally dir.delete(true)
  }

  // characterization
  test("a temporary H2 backend starts and serves despite the empty pre-created file, and is cleaned up on shutdown") {
    val port   = freePort
    val server = LocalServer(ServerConfig(port = port, backend = ServerBackend.H2, h2BackendConfig = Some(H2BackendConfig(inMemory = false))))
    val path   = server.h2FilePath
    val client = DatabaseProvider(MongoConfig("local_server_suite", port = port))
    try {
      val collection = client.dao("temp_h2_check")
      collection.insertOne(Document("key" -> "value")).result()
      assertEquals(collection.count().result(), 1L)
      assertEquals(collection.find().resultList().head.toBsonDocument.getString("key").getValue, "value")
    }
    finally {
      client.closeClient()
      server.shutdown()
    }
    assertNoH2Files(path)
  }

}
