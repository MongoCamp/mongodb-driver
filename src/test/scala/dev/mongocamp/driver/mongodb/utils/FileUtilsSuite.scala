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

  test("jar file system created by getFile is closed afterwards") {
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

  private def importTempFiles(): Set[String] = {
    val dir = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"))
    val ds  = java.nio.file.Files.newDirectoryStream(dir, "mongodb-driver-import*")
    try {
      val it = ds.iterator()
      Iterator.continually(it).takeWhile(_.hasNext).map(_.next().getFileName.toString).toSet
    }
    finally ds.close()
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
      val before = importTempFiles()
      val port   = server.getAddress.getPort
      intercept[java.io.IOException](FileUtils.getFile(new java.net.URL(s"http://localhost:$port/missing.json")))
      assertEquals(importTempFiles() -- before, Set.empty[String])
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
