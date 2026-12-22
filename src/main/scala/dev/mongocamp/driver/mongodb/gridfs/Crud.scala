package dev.mongocamp.driver.mongodb.gridfs

import java.io.InputStream
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.Document
import org.mongodb.scala.Observable

abstract class Crud extends Search {

  def deleteOne(id: ObjectId): Observable[Unit] = gridfsBucket.delete(id)

  def insertOne(
    fileName: String,
    stream: InputStream,
    metadata: AnyRef = Document(),
    chunkSizeBytes: Int = gridfsBucket.chunkSizeBytes
  ): Observable[ObjectId] = {
    upload(fileName, GridFSStreamObservable(stream, chunkSizeBytes), metadata, chunkSizeBytes)
  }

}
