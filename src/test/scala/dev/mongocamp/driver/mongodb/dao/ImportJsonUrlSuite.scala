package dev.mongocamp.driver.mongodb.dao

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.test.TestDatabase.ImportUrlTestDAO
import dev.mongocamp.driver.MongoImplicits
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.mongodb.scala.Document

class ImportJsonUrlSuite extends munit.FunSuite with MongoImplicits {

  private val jsonLine = """{ "name" : "Import Url Test" }"""

  override def beforeEach(context: BeforeEach): Unit = {
    ImportUrlTestDAO.drop().result()
  }

  test("importJsonFile supports a plain file: URL") {
    val tempFile = File.newTemporaryFile(prefix = "import-json-url-file", suffix = ".json")
    try {
      tempFile.appendLine(jsonLine)
      ImportUrlTestDAO.importJsonFile(tempFile.toJava.toURI.toURL).result()
      val count: Long = ImportUrlTestDAO.count()
      assertEquals(count, 1L)
    }
    finally tempFile.delete(swallowIOExceptions = true)
  }

  test("importJsonFile supports a file: URI") {
    val tempFile = File.newTemporaryFile(prefix = "import-json-url-uri", suffix = ".json")
    try {
      tempFile.appendLine(jsonLine)
      ImportUrlTestDAO.importJsonFile(tempFile.toJava.toURI).result()
      val count: Long = ImportUrlTestDAO.count()
      assertEquals(count, 1L)
    }
    finally tempFile.delete(swallowIOExceptions = true)
  }

  test("importJsonFile supports a jar:file: URL (sbt 2 packaged test resources)") {
    val jarFile = File.newTemporaryFile(prefix = "import-json-url-jar", suffix = ".jar")
    try {
      val jarOut = new JarOutputStream(jarFile.newOutputStream)
      try {
        jarOut.putNextEntry(new JarEntry("entry.json"))
        jarOut.write(jsonLine.getBytes("UTF-8"))
        jarOut.closeEntry()
      }
      finally jarOut.close()

      val jarUrl = new java.net.URL(s"jar:${jarFile.toJava.toURI.toURL}!/entry.json")
      ImportUrlTestDAO.importJsonFile(jarUrl).result()
      val count: Long = ImportUrlTestDAO.count()
      assertEquals(count, 1L)
    }
    finally jarFile.delete(swallowIOExceptions = true)
  }

  private val allOrNothingDao = new MongoDAO[Document](TestDatabase.provider, "import-all-or-nothing-test") {}

  private def withDao(body: => Unit): Unit = {
    allOrNothingDao.drop().result()
    try body
    finally allOrNothingDao.drop().result()
  }

  test("importJsonFile with malformed line imports nothing and reports the line") {
    withDao {
      val tempFile = File.newTemporaryFile(prefix = "import-json-malformed", suffix = ".json")
      try {
        tempFile.appendLine(jsonLine)
        tempFile.appendLine(jsonLine)
        tempFile.appendLine("""{ "name" : """)
        val e = intercept[IllegalArgumentException](allOrNothingDao.importJsonFile(tempFile))
        assert(e.getMessage.contains("line 3"), e.getMessage)
        assert(e.getCause.isInstanceOf[org.bson.json.JsonParseException], String.valueOf(e.getCause))
        assertEquals(allOrNothingDao.count().result(), 0L)
      }
      finally tempFile.delete(swallowIOExceptions = true)
    }
  }

  test("importJsonFile reports a line number that counts blank lines") {
    withDao {
      val tempFile = File.newTemporaryFile(prefix = "import-json-blank", suffix = ".json")
      try {
        tempFile.appendLine(jsonLine)
        tempFile.appendLine("")
        tempFile.appendLine("""{ "name" : """)
        val e = intercept[IllegalArgumentException](allOrNothingDao.importJsonFile(tempFile))
        assert(e.getMessage.contains("line 3"), e.getMessage)
        assertEquals(allOrNothingDao.count().result(), 0L)
      }
      finally tempFile.delete(swallowIOExceptions = true)
    }
  }

  test("importJsonFile of empty file succeeds without error") {
    withDao {
      val tempFile = File.newTemporaryFile(prefix = "import-json-empty", suffix = ".json")
      try {
        val result = allOrNothingDao.importJsonFile(tempFile).result()
        assert(result.wasAcknowledged())
        assertEquals(result.getInsertedCount, 0)
        assertEquals(allOrNothingDao.count().result(), 0L)
      }
      finally tempFile.delete(swallowIOExceptions = true)
    }
  }

  test("importJsonFile of a nonexistent file throws") {
    val missing = File.newTemporaryFile(prefix = "import-json-missing", suffix = ".json")
    missing.delete()
    intercept[java.io.FileNotFoundException](allOrNothingDao.importJsonFile(missing))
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

  test("importJsonFile(url) removes the temp file even if the import fails") {
    val server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0)
    server.createContext(
      "/bad.json",
      exchange => {
        val bytes = "{ \"name\" : ".getBytes("UTF-8")
        exchange.sendResponseHeaders(200, bytes.length.toLong)
        exchange.getResponseBody.write(bytes)
        exchange.close()
      }
    )
    server.start()
    try {
      val before = importTempFiles()
      val port   = server.getAddress.getPort
      intercept[IllegalArgumentException](allOrNothingDao.importJsonFile(new java.net.URL(s"http://localhost:$port/bad.json")))
      assertEquals(importTempFiles() -- before, Set.empty[String])
    }
    finally server.stop(0)
  }
}
