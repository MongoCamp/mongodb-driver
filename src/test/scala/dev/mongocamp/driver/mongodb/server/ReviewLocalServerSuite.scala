package dev.mongocamp.driver.mongodb.server

import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import scala.jdk.CollectionConverters._

class ReviewLocalServerSuite extends munit.FunSuite {

  private def tempFiles: Set[String] = {
    val stream = Files.list(Path.of(System.getProperty("java.io.tmpdir")))
    try stream.iterator().asScala.map(_.getFileName.toString).filter(_.startsWith("local-mongodb-server-")).toSet
    finally stream.close()
  }

  test("a failing bind removes the temporary H2 file") {
    val occupied = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    try {
      val before = tempFiles
      intercept[Throwable] {
        LocalServer(
          ServerConfig(host = "127.0.0.1", port = occupied.getLocalPort, backend = ServerBackend.H2, h2BackendConfig = Some(H2BackendConfig(inMemory = false)))
        )
      }
      assertEquals(tempFiles.diff(before), Set.empty[String])
    }
    finally occupied.close()
  }
}
