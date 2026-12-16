package dev.mongocamp.driver.mongodb.gridfs

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.model.ImageMetadata
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import org.bson.types.ObjectId
import org.mongodb.scala.gridfs.GridFSFile

class GridFsExamplesSuite extends munit.FunSuite {
  test("upload, find, download, rename and delete") {
    val file = File(ImageDAOSourcePath + "scala-logo.png")
    // #region gridfs-upload
    val oid: ObjectId = ImageFilesDAO.uploadFile(file.name, file, ImageMetadata("docs-example", group = "docs-example")).result()
    // #endregion gridfs-upload
    // #region gridfs-find
    val gridFile: GridFSFile     = ImageFilesDAO.findById(oid).result()
    val byMeta: List[GridFSFile] = ImageFilesDAO.findByMetadataValue("group", "docs-example").resultList()
    // #endregion gridfs-find
    assertEquals(gridFile.getFilename, "scala-logo.png")
    assertEquals(byMeta.size, 1)
    // #region gridfs-download
    val target     = File.newTemporaryFile(suffix = file.name)
    val size: Long = ImageFilesDAO.downloadFileResult(oid, target)
    // #endregion gridfs-download
    assert(size > 0)
    // #region gridfs-rename-delete
    ImageFilesDAO.renameFile(oid, "renamed.png").result()
    ImageFilesDAO.deleteOne(oid).result()
    // #endregion gridfs-rename-delete
    assertEquals(ImageFilesDAO.findById(oid).resultOption(), None)
  }
}
