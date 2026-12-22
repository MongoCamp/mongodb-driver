package dev.mongocamp.driver.mongodb.utils
import better.files.File
import java.net.URI
import java.net.URL
import java.nio.file.FileSystem
import java.nio.file.FileSystemNotFoundException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

object FileUtils {

  /** Returns the content of the URL as a file. `file:` URLs are returned directly. For all other protocols the content is copied into a temporary file
    * that is NOT deleted automatically: the caller must delete the returned file when done.
    */
  def getFile(url: URL): File = {
    if (url.getProtocol == "file") {
      File(url)
    }
    else {
      // jar: URLs are read through their JarURLConnection, no jar file system is opened (so none can be closed under another user)
      // open the stream first: a failing URL must not leave an empty temp file behind
      val inputStream = url.openStream()
      try {
        val tempFile = File.newTemporaryFile("mongodb-driver-import", ".json")
        try {
          Files.copy(inputStream, tempFile.path, StandardCopyOption.REPLACE_EXISTING)
          tempFile
        }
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

  /** Strings with a URI scheme (`file:`, `jar:`, `https:`, ...) are handled as URIs, everything else (absolute or relative paths) as a plain file path. */
  def getFile(string: String): File = {
    val uri = scala.util.Try(new URI(string)).toOption
    uri match {
      // a single letter scheme is a Windows drive letter (C:\dir\file)
      case Some(u) if u.getScheme != null && u.getScheme.length > 1 => getFile(u)
      case _                                                         => File(string)
    }
  }

  def getFile(path: Path): File = File(path)

  @deprecated("unused, returns a file system the caller must not close", "4.0.0")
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
