package dev.mongocamp.driver.mongodb.server

import better.files.File
import de.bwaldvogel.mongo.backend.h2.H2Backend
import de.bwaldvogel.mongo.backend.memory.MemoryBackend
import de.bwaldvogel.mongo.MongoServer
import dev.mongocamp.driver.mongodb.server.ServerConfig.DefaultServerConfigPathPrefix

case class LocalServer(serverConfig: ServerConfig = ServerConfig()) {
  private var h2Path            = "undefined"
  private var h2PathIsTemporary = false

  private val server: MongoServer = {
    if (ServerBackend.H2 == serverConfig.backend)
      if (serverConfig.h2BackendConfig.isDefined && !serverConfig.h2BackendConfig.get.inMemory) {
        if (serverConfig.h2BackendConfig.get.path.isDefined) {
          h2Path = serverConfig.h2BackendConfig.get.path.get
        }
        else {
          h2Path = File.newTemporaryFile("local-mongodb-server-", ".h2").path.toString
          h2PathIsTemporary = true
        }
        try createH2Server(h2Path)
        catch {
          case e: Throwable =>
            // opening the backend failed: the temporary store file must not stay behind
            if (h2PathIsTemporary) deleteH2Files()
            throw e
        }
      }
      else {
        createH2InMemoryServer
      }
    else {
      createInMemoryServer
    }
  }

  try server.bind(serverConfig.host, serverConfig.port)
  catch {
    case e: Throwable =>
      // the backend (and a temporary store file) must not outlive a server that never started
      try shutdown()
      catch {
        case suppressed: Throwable => e.addSuppressed(suppressed)
      }
      throw e
  }

  def name: String = serverConfig.serverName

  def h2FilePath: String = h2Path

  def shutdown(): Unit = {
    try server.shutdown()
    finally {
      if (h2PathIsTemporary) {
        deleteH2Files()
      }
    }
  }

  private def deleteH2Files(): Unit = List(h2Path, h2Path + ".mv.db", h2Path + ".trace.db").foreach(
    f => File(f).delete(true)
  )

  private def createInMemoryServer: MongoServer = new MongoServer(new MemoryBackend())

  private def createH2InMemoryServer: MongoServer = new MongoServer(H2Backend.inMemory())

  private def createH2Server(path: String): MongoServer = new MongoServer(new H2Backend(path))

}

object LocalServer {

  def fromPath(configPath: String = DefaultServerConfigPathPrefix): LocalServer = LocalServer(ServerConfig.fromPath(configPath))

}
