package dev.mongocamp.driver.mongodb.test

import java.nio.file.Files
import java.nio.file.Path

/** Helper to check that `FileUtils.getFile` leaves no `mongodb-driver-import*` temp file behind.
  *
  * The tmpdir is shared with other processes, so a leak is only reported for files that are new compared to the snapshot, were modified after the snapshot was
  * taken and satisfy `belongsToTest` (a content check). Residual limitation: a foreign process that creates a matching file (for example an empty one while it
  * is still being written) inside the test window can still be counted; the content predicate keeps that window tiny.
  */
object ImportTempFiles {

  final case class Snapshot(names: Set[String], takenAt: Long)

  def snapshot(): Snapshot = Snapshot(listFiles().map(_.getFileName.toString).toSet, System.currentTimeMillis())

  def leaked(before: Snapshot)(belongsToTest: Array[Byte] => Boolean): Set[String] =
    listFiles()
      .filterNot(
        path => before.names.contains(path.getFileName.toString)
      )
      .filter(
        path =>
          try Files.getLastModifiedTime(path).toMillis >= before.takenAt - 1000 && belongsToTest(Files.readAllBytes(path))
          catch { case _: java.io.IOException => false }
      )
      .map(_.getFileName.toString)
      .toSet

  private def listFiles(): List[Path] = {
    val dir = Path.of(System.getProperty("java.io.tmpdir"))
    val ds  = Files.newDirectoryStream(dir, "mongodb-driver-import*")
    try {
      val it = ds.iterator()
      Iterator.continually(it).takeWhile(_.hasNext).map(_.next()).toList
    }
    finally ds.close()
  }
}
