package dev.mongocamp.driver.mongodb.server

import better.files.File

class LocalServerSuite extends munit.FunSuite {

  private def freePort: Int = {
    val socket = new java.net.ServerSocket(0)
    try socket.getLocalPort
    finally socket.close()
  }

  private def exists(path: String): Boolean = File(path).exists || File(path + ".mv.db").exists || File(path + ".trace.db").exists

  test("shutdown deletes the generated temporary H2 file") {
    val server = LocalServer(ServerConfig(port = freePort, backend = ServerBackend.H2, h2BackendConfig = Some(H2BackendConfig(inMemory = false))))
    val path   = server.h2FilePath
    try {
      assert(exists(path))
    }
    finally {
      server.shutdown()
    }
    assert(!exists(path))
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
    try assert(exists(path))
    finally dir.delete(true)
  }

}
