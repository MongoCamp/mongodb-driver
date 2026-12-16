package dev.mongocamp.driver.mongodb.server

import better.files.File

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

}
