package dev.mongocamp.driver.mongodb.utils

import java.io.ByteArrayInputStream
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.security.MessageDigest

/** Regression guard (G): a non-file URL is copied completely; green before and after the switch to a stream copy. */
class ReviewFileUtilsSuite extends munit.FunSuite {

  private def sha(bytes: Array[Byte]): String = MessageDigest.getInstance("SHA-256").digest(bytes).map("%02x".format(_)).mkString

  test("getFile copies a 20 MB non-file URL with size and checksum intact") {
    val data = Array.tabulate[Byte](20 * 1024 * 1024)(
      i => ((i * 31) ^ (i >> 8)).toByte
    )
    val handler = new URLStreamHandler {
      override def openConnection(u: URL): URLConnection = new URLConnection(u) {
        override def connect(): Unit                     = ()
        override def getInputStream: java.io.InputStream = new ByteArrayInputStream(data)
      }
    }
    // URL.of(URI, handler) needs JDK 20+, a custom stream handler has no other constructor
    @annotation.nowarn("cat=deprecation")
    val file = FileUtils.getFile(new URL(null, "mem://data/big.bin", handler))
    try {
      assertEquals(file.size, data.length.toLong)
      assertEquals(sha(file.byteArray), sha(data))
    }
    finally file.delete(swallowIOExceptions = true)
  }
}
