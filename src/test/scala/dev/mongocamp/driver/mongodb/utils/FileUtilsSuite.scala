package dev.mongocamp.driver.mongodb.utils

import better.files.File
import dev.mongocamp.driver.mongodb.test.ImportTempFiles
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

      val jarUrl   = java.net.URI.create(s"jar:${jarFile.toJava.toURI.toURL}!/entry.json").toURL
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
      val resolved = FileUtils.getFile(java.net.URI.create(s"http://localhost:$port/data.json").toURL)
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

      val jarUrl = java.net.URI.create(s"jar:${jarFile.toJava.toURI.toURL}!/entry.json").toURL
      val result = FileUtils.getFile(jarUrl)
      assertEquals(result.contentAsString, jsonLine)
      intercept[java.nio.file.FileSystemNotFoundException](java.nio.file.FileSystems.getFileSystem(jarUrl.toURI))
    }
    finally jarFile.delete(swallowIOExceptions = true)
  }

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
      val before = ImportTempFiles.snapshot()
      val port   = server.getAddress.getPort
      intercept[java.io.IOException](FileUtils.getFile(java.net.URI.create(s"http://localhost:$port/missing.json").toURL))
      // a failed open leaves an empty temp file behind (if at all)
      assertEquals(ImportTempFiles.leaked(before)(_.isEmpty), Set.empty[String])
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

      val jarUrl = java.net.URI.create(s"jar:${jarFile.toJava.toURI.toURL}!/entry.json").toURL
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

  test("getFile accepts a java.nio Path and plain path strings") {
    val tempFile = File.newTemporaryFile(prefix = "file-utils-path", suffix = ".json")
    try {
      tempFile.appendLine(jsonLine)
      assertEquals(FileUtils.getFile(tempFile.path).contentAsString.trim, jsonLine)
      assertEquals(FileUtils.getFile(tempFile.pathAsString).contentAsString.trim, jsonLine)
      assertEquals(FileUtils.getFile(tempFile.toJava.toURI.toString).contentAsString.trim, jsonLine)
    }
    finally tempFile.delete(swallowIOExceptions = true)
  }
}
