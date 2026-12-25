package dev.mongocamp.driver.mongodb.gridfs

import com.mongodb.event.CommandListener
import com.mongodb.event.CommandStartedEvent
import com.mongodb.MongoGridFSException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import org.bson.types.ObjectId
import org.mongodb.scala.bson.BsonDouble
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.bson.BsonObjectId
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.BsonValue
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.Document
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

class GridFSFileInfoSuite extends munit.FunSuite {

  override def munitTimeout: Duration = 60.seconds

  private val Batch = Base.DefaultDownloadChunksPerBatch

  /** The body gets a function that returns the collections queried by a block. */
  private def withDao(name: String)(body: (GridFSDAO, (=> Any) => List[String]) => Unit): Unit = {
    val queries  = new ConcurrentLinkedQueue[String]()
    val listener = new CommandListener {
      override def commandStarted(event: CommandStartedEvent): Unit =
        if (event.getCommandName == "find") queries.add(event.getCommand.getString("find").getValue.split('.').last)
    }
    val provider                             = DatabaseProvider(MongoConfig.fromPath("unit.test.mongo").copy(commandListener = List(listener)))
    val dao                                  = new GridFSDAO(provider, s"file_info_$name") {}
    def queried(block: => Any): List[String] = {
      queries.clear()
      block
      queries.asScala.toList
    }
    try {
      dao.drop().result(60)
      body(dao, block => queried(block))
    }
    finally {
      dao.drop().result(60)
      provider.closeClient()
    }
  }

  private def randomBytes(size: Int): Array[Byte] = {
    val bytes = new Array[Byte](size)
    new scala.util.Random(size).nextBytes(bytes)
    bytes
  }

  private def insert(dao: GridFSDAO, bytes: Array[Byte]): GridFSFileInfo = {
    val id = dao.insertOne("file.bin", new ByteArrayInputStream(bytes), chunkSizeBytes = 1024).result()
    GridFSFileInfo.fromFile(dao.findById(id).result())
  }

  private def content(dao: GridFSDAO, info: GridFSFileInfo): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    dao.downloadStreamResult(info, out, 20.seconds)
    out.toByteArray
  }

  test("known values avoid the query of the files, the content is the same on both ways") {
    withDao("content") {
      (dao, queried) =>
        List(0, 10, 1024, 1025, 25 * 1024 - 100).foreach {
          size =>
            val bytes = randomBytes(size)
            val info  = insert(dao, bytes)
            assertEquals(info, GridFSFileInfo(info.id, size.toLong, 1024, "file.bin"))
            val chunkQuery                         = if (size == 0) Nil else List("chunks")
            def read(file: Option[GridFSFileInfo]) = dao.downloadToObservable(info.id, file, Batch).resultList(20).flatMap(_.array()).toSeq
            assertEquals(queried(assertEquals(read(Some(info)), bytes.toSeq)), chunkQuery)
            assertEquals(queried(assertEquals(read(None), bytes.toSeq)), "files" :: chunkQuery)
        }
    }
  }

  test("all variants with known values query only the chunks") {
    withDao("variants") {
      (dao, queried) =>
        val bytes  = randomBytes(5000)
        val info   = insert(dao, bytes)
        val target = better.files.File.newTemporaryFile()
        def out    = new ByteArrayOutputStream()
        try {
          val downloads = List[() => Long](
            () => dao.downloadToObservable(info).resultList(20).map(_.remaining().toLong).sum,
            () => dao.downloadToObservable(info, 2).resultList(20).map(_.remaining().toLong).sum,
            () => scala.concurrent.Await.result(dao.download(info, target).done, 20.seconds),
            () => scala.concurrent.Await.result(dao.download(info, target, 2).done, 20.seconds),
            () => scala.concurrent.Await.result(dao.download(info, out).done, 20.seconds),
            () => scala.concurrent.Await.result(dao.download(info, out, 2).done, 20.seconds),
            () => dao.downloadFileResult(info, target),
            () => dao.downloadFileResult(info, target, 20.seconds),
            () => dao.downloadFileResult(info, target, 20.seconds, 2),
            () => dao.downloadStreamResult(info, out),
            () => dao.downloadStreamResult(info, out, 20.seconds),
            () => dao.downloadStreamResult(info, out, 20.seconds, 2)
          )
          downloads.foreach(
            download => assertEquals(queried(assertEquals(download(), 5000L)), List("chunks"))
          )
          assertEquals(target.byteArray.toSeq, bytes.toSeq)
          intercept[IllegalArgumentException](dao.download(info, target, 0))
          assertEquals(target.byteArray.toSeq, bytes.toSeq)
        }
        finally target.delete()
    }
  }

  test("values of another file are rejected before any query") {
    withDao("other_id") {
      (dao, queried) =>
        val info = insert(dao, randomBytes(10))
        assertEquals(queried(intercept[IllegalArgumentException](dao.downloadToObservable(new ObjectId(), Some(info), Batch))), Nil)
    }
  }

  test("a deleted file is an error, except an empty one") {
    withDao("deleted") {
      (dao, _) =>
        val info  = insert(dao, randomBytes(3000))
        val empty = insert(dao, Array())
        dao.deleteOne(info.id).result()
        dao.deleteOne(empty.id).result()
        assert(intercept[MongoGridFSException](content(dao, info)).getMessage.contains("chunk 0"))
        assertEquals(content(dao, empty).length, 0)
    }
  }

  test("a wrong length or chunk size is an error") {
    withDao("wrong") {
      (dao, _) =>
        val info = insert(dao, randomBytes(3000))
        List(
          info.copy(length = 2999),
          info.copy(length = 3001),
          info.copy(length = 2048),
          info.copy(length = 4000),
          info.copy(length = Long.MaxValue),
          info.copy(chunkSize = 1000),
          info.copy(chunkSize = 2048),
          info.copy(chunkSize = 4096)
        ).foreach(
          wrong => intercept[MongoGridFSException](content(dao, wrong))
        )
        assertEquals(content(dao, info).length, 3000)
    }
  }

  test("a stored file with an invalid chunk size is an error, not a hanging download") {
    withDao("stored_invalid") {
      (dao, _) =>
        val info = insert(dao, randomBytes(3000))
        dao.filesCollection.updateOne(equal("_id", info.id), org.mongodb.scala.model.Updates.set("chunkSize", 0)).result()
        intercept[IllegalArgumentException](dao.downloadStreamResult(info.id, new ByteArrayOutputStream(), 20.seconds))
    }
  }

  private val id                                            = new ObjectId()
  private def document(fields: (String, BsonValue)*)        = Document(fields)
  private def file(length: BsonValue, chunkSize: BsonValue) =
    document("_id" -> BsonObjectId(id), "length" -> length, "chunkSize" -> chunkSize, "filename" -> BsonString("a"), "metadata" -> BsonNull())

  test("fromDocument reads whole numbers of every type") {
    val lengths    = List(BsonInt32(3000), BsonInt64(3000), BsonDouble(3000))
    val chunkSizes = List(BsonInt32(1024), BsonInt64(1024), BsonDouble(1024))
    for {
      length    <- lengths
      chunkSize <- chunkSizes
    }
      assertEquals(GridFSFileInfo.fromDocument(file(length, chunkSize)), Some(GridFSFileInfo(id, 3000, 1024, "a")))
  }

  test("fromDocument is None for missing and invalid values") {
    val valid = file(BsonInt64(3000), BsonInt32(1024))
    List("_id", "length", "chunkSize").foreach(
      field => assertEquals(GridFSFileInfo.fromDocument(valid - field), None, field)
    )
    assertEquals(GridFSFileInfo.fromDocument(document("_id" -> BsonString("x"), "length" -> BsonInt32(1), "chunkSize" -> BsonInt32(1))), None)
    List(BsonInt32(0), BsonInt32(-1), BsonInt64(Int.MaxValue + 1L), BsonDouble(1.5), BsonDouble(Double.NaN), BsonString("1"), BsonNull()).foreach(
      chunkSize => assertEquals(GridFSFileInfo.fromDocument(file(BsonInt32(1), chunkSize)), None, chunkSize.toString)
    )
    List(BsonInt64(-1), BsonDouble(0.5), BsonDouble(Double.PositiveInfinity), BsonDouble(1e19), BsonString("1")).foreach(
      length => assertEquals(GridFSFileInfo.fromDocument(file(length, BsonInt32(1))), None, length.toString)
    )
  }

  test("a missing file name is empty") {
    val valid = file(BsonInt64(0), BsonInt32(1024))
    assertEquals(GridFSFileInfo.fromDocument(valid - "filename"), Some(GridFSFileInfo(id, 0, 1024)))
    assertEquals(GridFSFileInfo.fromValues(id, 0, 1024, null).map(_.fileName), Some(""))
  }

  test("fromValues is None for invalid values, the constructor throws") {
    assertEquals(GridFSFileInfo.fromValues(id, 1, 2, "a"), Some(GridFSFileInfo(id, 1, 2, "a")))
    assertEquals(GridFSFileInfo.fromValues(null, 1, 2), None)
    assertEquals(GridFSFileInfo.fromValues(id, -1, 2), None)
    assertEquals(GridFSFileInfo.fromValues(id, 1, 0), None)
    assertEquals(GridFSFileInfo.fromValues(id, 1, Int.MaxValue + 1L), None)
    intercept[IllegalArgumentException](GridFSFileInfo(null, 1, 2))
    intercept[IllegalArgumentException](GridFSFileInfo(id, -1, 2))
    intercept[IllegalArgumentException](GridFSFileInfo(id, 1, 0))
  }
}
