package dev.mongocamp.driver.mongodb.gridfs

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.gridfs.GridFSFindObservable
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.Document

abstract class Search extends Base {

  def find(filter: Bson = Document(), sort: Bson = Document(), limit: Int = 0): GridFSFindObservable =
    if (limit > 0)
      gridfsBucket.find(filter).sort(sort).limit(limit)
    else
      gridfsBucket.find(filter).sort(sort)

  def findById(oid: ObjectId): GridFSFindObservable = find(equal(DatabaseProvider.ObjectIdKey, oid))

  def find(key: String, value: Any): GridFSFindObservable =
    find(equal(key, BsonConverter.toBson(value)))

  def findByMetadataValue(key: String, value: Any): GridFSFindObservable =
    find(createMetadataKey(key), value)

}
