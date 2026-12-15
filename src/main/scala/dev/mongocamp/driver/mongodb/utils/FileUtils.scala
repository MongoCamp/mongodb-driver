package dev.mongocamp.driver.mongodb.utils
import better.files.File
import java.net.URI
import java.net.URL
import java.nio.file.FileSystem
import java.nio.file.FileSystemNotFoundException
import java.nio.file.FileSystems
import java.nio.file.Path

object FileUtils {

  /** Returns the content of the URL as a file. `file:` URLs are returned directly. For all other protocols the content is copied into a temporary file
    * that is NOT deleted automatically: the caller must delete the returned file when done.
    */
  def getFile(url: URL): File = {
    if (url.getProtocol == "file") {
      File(url)
    }
    else {
      if (url.getProtocol == "jar") {
        val uri = url.toURI
        val existed =
          try {
            FileSystems.getFileSystem(uri)
            true
          }
          catch {
            case _: FileSystemNotFoundException => false
          }
        val (_, fileSystem) = resolveResourcePath(uri)
        // close only a file system created by this call, never one that was already open
        if (!existed) fileSystem.foreach(_.close())
      }
      // open the stream first: a failing URL must not leave an empty temp file behind
      val inputStream = url.openStream()
      try {
        val tempFile = File.newTemporaryFile("mongodb-driver-import", ".json")
        try
          tempFile.writeBytes(inputStream.readAllBytes().iterator)
        catch {
          case e: Throwable =>
            tempFile.delete(swallowIOExceptions = true)
            throw e
        }
      }
      finally
        inputStream.close()
    }
  }

  def getFile(uri: URI): File = getFile(uri.toURL)

  def getFile(string: String): File = getFile(new URI(string))

  def getFile(path: Path): File = getFile(path.toString)

  def resolveResourcePath(uri: URI): (Path, Option[FileSystem]) = {
    if (uri.getScheme == "jar") {
      val fs =
        try
          FileSystems.getFileSystem(uri)
        catch {
          case _: FileSystemNotFoundException =>
            FileSystems.newFileSystem(uri, java.util.Collections.emptyMap[String, Any]())
        }
      (fs.getPath(uri.getSchemeSpecificPart.substring(uri.getSchemeSpecificPart.indexOf('!') + 1)), Some(fs))
    }
    else {
      (Path.of(uri), None)
    }
  }
}
