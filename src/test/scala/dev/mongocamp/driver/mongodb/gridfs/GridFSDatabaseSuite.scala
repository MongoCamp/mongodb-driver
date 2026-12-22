package dev.mongocamp.driver.mongodb.gridfs

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.model.ImageMetadata
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeoutException
import org.bson.types.ObjectId
import org.mongodb.scala.Document
import scala.concurrent.duration._

class GridFSDatabaseSuite extends munit.FunSuite with GridfsDatabaseFunctions {

  override def munitTimeout: Duration = 30.seconds

  object DownloadFilesDAO extends GridFSDAO(provider, "download_wait_test")

  test("an empty metadata update map is rejected before the request is sent") {
    intercept[IllegalArgumentException](ImageFilesDAO.updateMetadataElements(Map[String, Any](), Map[String, Any]()))
  }

  private def withDownloadFile(body: ObjectId => Unit): Unit = {
    val file = File(ImageDAOSourcePath + "scala-logo.png")
    val oid  = DownloadFilesDAO.insertOne(file.name, file.newInputStream).result()
    try body(oid)
    finally DownloadFilesDAO.drop().result(60)
  }

  test("download with failing OutputStream terminates with an error instead of hanging") {
    withDownloadFile {
      oid =>
        val failing = new OutputStream { def write(b: Int): Unit = throw new IOException("disk full") }
        val error   = intercept[IOException](DownloadFilesDAO.downloadStreamResult(oid, failing, 5.seconds))
        assertEquals(error.getMessage, "disk full")
    }
  }

  test("download result length equals file length") {
    withDownloadFile {
      oid =>
        val out    = new ByteArrayOutputStream()
        val length = DownloadFilesDAO.downloadStreamResult(oid, out)
        assertEquals(length, File(ImageDAOSourcePath + "scala-logo.png").size)
        assertEquals(out.size().toLong, length)
    }
  }

  test("download of a multi-chunk file is byte-identical") {
    val content = new Array[Byte](10 * 1024 + 123)
    new scala.util.Random(42).nextBytes(content)
    val oid = DownloadFilesDAO.insertOne("multi-chunk.bin", new java.io.ByteArrayInputStream(content), chunkSizeBytes = 1024).result()
    try {
      val out    = new ByteArrayOutputStream()
      val length = DownloadFilesDAO.downloadStreamResult(oid, out)
      assertEquals(length, content.length.toLong)
      assertEquals(out.toByteArray.toList, content.toList)
    }
    finally DownloadFilesDAO.drop().result(60)
  }

  test("streamObserverResult times out with TimeoutException when no data arrives") {
    val observer = GridFSStreamObserver(new ByteArrayOutputStream())
    intercept[TimeoutException](DownloadFilesDAO.streamObserverResult(observer, 200.millis))
  }

  object LimitFilesDAO extends GridFSDAO(provider, "limit_chunk_test")

  test("gridfs find respects limit") {
    val file = File(ImageDAOSourcePath + "scala-logo.png")
    try {
      (1 to 3).foreach(
        _ => LimitFilesDAO.insertOne(file.name, file.newInputStream).result()
      )
      assertEquals(LimitFilesDAO.find(Document(), Document(), 2).resultList().size, 2)
      assertEquals(LimitFilesDAO.find(Document(), Document(), 0).resultList().size, 3)
    }
    finally LimitFilesDAO.drop().result(60)
  }

  test("gridfs default chunk size is 256 KiB") {
    val file = File(ImageDAOSourcePath + "scala-logo.png")
    try {
      val oid = LimitFilesDAO.insertOne(file.name, file.newInputStream).result()
      assertEquals(LimitFilesDAO.findById(oid).result().getChunkSize, 1024 * 256)
      val oid2 = LimitFilesDAO.uploadFile(file.name, file).result()
      assertEquals(LimitFilesDAO.findById(oid2).result().getChunkSize, 1024 * 256)
    }
    finally LimitFilesDAO.drop().result(60)
  }

  test("find file") {
    val fileName = "scala-logo.jpg"

    val file = findImage("filename", fileName)
    assertEquals(file.getFilename, fileName)
  }

  test("insert file and check") {
    val fileName = "scala-logo.png"

    val filePath      = ImageDAOSourcePath + fileName
    val uploadBytes   = File(filePath).bytes.toList
    val oid: ObjectId = insertImage(filePath, ImageMetadata("template1", group = "templates"))

    val file = findImage(oid)
    assertEquals(file.getFilename, fileName)
    assertEquals(file.getMetadata.get("name").toString, "template1")

    ImageFilesDAO.renameFile(oid, "test.png").result()
    assertEquals(findImage(oid).getFilename, "test.png")

    val downloadedFile = File.newTemporaryFile(suffix = fileName)
    val result: Long   = downloadImage(oid, downloadedFile.toString())

    assert(result != -1)

    assert(downloadedFile.exists)

    val downloadBytes = downloadedFile.bytes.toList

    assertEquals(downloadBytes.size, uploadBytes.size)
    assertEquals(downloadBytes, uploadBytes)
  }

  test("update metadata") {
    val files = findImages("group", "logos")
    assertEquals(files.size, 1)
    assertEquals(files.head.getMetadata.get("name").toString, "logo2")

    // update complete metadata for one file
    updateMetadata(files.head, ImageMetadata("logo22"))
    // update metadata entry for all files
    updateMetadataElements(Map(), Map("group" -> "logos3", "newKey" -> "newEntryValue"))

    val file = findImage(files.head)
    assertEquals(file.getMetadata.get("name").toString, "logo22")
    assertEquals(file.getMetadata.get("newKey").toString, "newEntryValue")
  }

  test("deleteImage and dropIndexOnImages run their operation") {
    val oid        = insertImage(ImageDAOSourcePath + "scala-logo.png", ImageMetadata("to-delete", group = "delete-helper"))
    val before     = imagesCount
    val indexName  = createIndexOnImages("group")
    def indexNames = ImageFilesDAO.Files.indexList().map(_.name)
    assert(indexNames.contains(indexName))
    dropIndexOnImages(indexName)
    assert(!indexNames.contains(indexName))
    deleteImage(oid)
    assertEquals(imagesCount, before - 1)
    assert(findImages("group", "delete-helper").isEmpty)
  }

  test("find stats in file") {
    val fileStats  = ImageFilesDAO.fileCollectionStatus.result()
    val chunkStats = ImageFilesDAO.chunkCollectionStats.result()

    assert(fileStats.count > 0)
    assert(chunkStats.storageSize > 0)
  }

  override def beforeAll(): Unit = {
    dropImages()
    insertImage(ImageDAOSourcePath + "scala-logo.jpg", ImageMetadata("logo2", indexSet = Set(5, 6, 7)))
    assertEquals(imagesCount, 1L)

    val file = File(ImageDAOTargetPath)
    if (!file.exists) {
      file.createDirectory()
    }
  }

}
