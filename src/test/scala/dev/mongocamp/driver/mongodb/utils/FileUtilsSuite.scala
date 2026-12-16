package dev.mongocamp.driver.mongodb.utils

import better.files.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class FileUtilsSuite extends munit.FunSuite {

  private val jsonLine = """{ "name" : "Import Url Test" }"""

  test("getFileByUrl supports a plain file: URL") {
    val tempFile = File.newTemporaryFile(prefix = "file-utils-url-file", suffix = ".json")
    try {
      tempFile.appendLine(jsonLine)
      val resolved = FileUtils.getFile(tempFile.toJava.toURI.toURL)
      assertEquals(resolved.contentAsString.trim, jsonLine)
    }
    finally tempFile.delete(swallowIOExceptions = true)
  }

  test("getFileByUrl supports a file: URI") {
    val tempFile = File.newTemporaryFile(prefix = "file-utils-url-uri", suffix = ".json")
    try {
      tempFile.appendLine(jsonLine)
      val resolved = FileUtils.getFile(tempFile.toJava.toURI)
      assertEquals(resolved.contentAsString.trim, jsonLine)
    }
    finally tempFile.delete(swallowIOExceptions = true)
  }

  test("getFileByUrl supports a jar:file: URL (sbt 2 packaged test resources)") {
    val jarFile = File.newTemporaryFile(prefix = "file-utils-url-jar", suffix = ".jar")
    try {
      val jarOut = new JarOutputStream(jarFile.newOutputStream)
      try {
        jarOut.putNextEntry(new JarEntry("entry.json"))
        jarOut.write(jsonLine.getBytes("UTF-8"))
        jarOut.closeEntry()
      }
      finally jarOut.close()

      val jarUrl   = new java.net.URL(s"jar:${jarFile.toJava.toURI.toURL}!/entry.json")
      val resolved = FileUtils.getFile(jarUrl)
      assertEquals(resolved.contentAsString, jsonLine)
    }
    finally jarFile.delete(swallowIOExceptions = true)
  }

  test("getFile supports http URLs") {
    val server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0)
    server.createContext(
      "/data.json",
      exchange => {
        val bytes = jsonLine.getBytes("UTF-8")
        exchange.sendResponseHeaders(200, bytes.length.toLong)
        exchange.getResponseBody.write(bytes)
        exchange.close()
      }
    )
    server.start()
    try {
      val port     = server.getAddress.getPort
      val resolved = FileUtils.getFile(new java.net.URL(s"http://localhost:$port/data.json"))
      try assertEquals(resolved.contentAsString.trim, jsonLine)
      finally resolved.delete(swallowIOExceptions = true)
    }
    finally server.stop(0)
  }

  test("getFile on a jar: URL opens no jar file system") {
    val jarFile = File.newTemporaryFile(prefix = "file-utils-url-jar-close", suffix = ".jar")
    try {
      val jarOut = new JarOutputStream(jarFile.newOutputStream)
      try {
        jarOut.putNextEntry(new JarEntry("entry.json"))
        jarOut.write(jsonLine.getBytes("UTF-8"))
        jarOut.closeEntry()
      }
      finally jarOut.close()

      val jarUrl = new java.net.URL(s"jar:${jarFile.toJava.toURI.toURL}!/entry.json")
      val result = FileUtils.getFile(jarUrl)
      assertEquals(result.contentAsString, jsonLine)
      intercept[java.nio.file.FileSystemNotFoundException](java.nio.file.FileSystems.getFileSystem(jarUrl.toURI))
    }
    finally jarFile.delete(swallowIOExceptions = true)
  }

  // Other processes may create "mongodb-driver-import*" files in the shared tmpdir at the same time, so only new files that can be
  // attributed to this test count as leaked: `belongsToTest` looks at the file content.
  private def leakedImportFiles(before: Set[String])(belongsToTest: Array[Byte] => Boolean): Set[String] = {
    val dir = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"))
    val ds  = java.nio.file.Files.newDirectoryStream(dir, "mongodb-driver-import*")
    try {
      val it = ds.iterator()
      Iterator
        .continually(it)
        .takeWhile(_.hasNext)
        .map(_.next())
        .filterNot(path => before.contains(path.getFileName.toString))
        .filter(path => try belongsToTest(java.nio.file.Files.readAllBytes(path)) catch { case _: java.io.IOException => false })
        .map(_.getFileName.toString)
        .toSet
    }
    finally ds.close()
  }

  private def importTempFiles(): Set[String] = leakedImportFiles(Set.empty)(_ => true)

  test("getFile leaves no temp file behind when opening the URL fails") {
    val server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0)
    server.createContext(
      "/missing.json",
      exchange => {
        exchange.sendResponseHeaders(404, -1)
        exchange.close()
      }
    )
    server.start()
    try {
      val before = importTempFiles()
      val port   = server.getAddress.getPort
      intercept[java.io.IOException](FileUtils.getFile(new java.net.URL(s"http://localhost:$port/missing.json")))
      // a failed open leaves an empty temp file behind (if at all)
      assertEquals(leakedImportFiles(before)(_.isEmpty), Set.empty[String])
    }
    finally server.stop(0)
  }

  test("jar file system opened by the caller stays open after getFile") {
    val jarFile = File.newTemporaryFile(prefix = "file-utils-url-jar-foreign", suffix = ".jar")
    try {
      val jarOut = new JarOutputStream(jarFile.newOutputStream)
      try {
        jarOut.putNextEntry(new JarEntry("entry.json"))
        jarOut.write(jsonLine.getBytes("UTF-8"))
        jarOut.closeEntry()
      }
      finally jarOut.close()

      val jarUrl = new java.net.URL(s"jar:${jarFile.toJava.toURI.toURL}!/entry.json")
      val fs     = java.nio.file.FileSystems.newFileSystem(jarUrl.toURI, java.util.Collections.emptyMap[String, Any]())
      try {
        val result = FileUtils.getFile(jarUrl)
        assertEquals(result.contentAsString, jsonLine)
        assert(fs.isOpen)
      }
      finally fs.close()
    }
    finally jarFile.delete(swallowIOExceptions = true)
  }
}
