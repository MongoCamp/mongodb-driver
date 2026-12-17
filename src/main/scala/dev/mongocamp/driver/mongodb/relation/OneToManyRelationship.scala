package dev.mongocamp.driver.mongodb.relation

import dev.mongocamp.driver.mongodb.relation.RelationCache.addCachedValue
import dev.mongocamp.driver.mongodb.relation.RelationCache.getCachedValueOption
import dev.mongocamp.driver.mongodb.GenericObservable
import dev.mongocamp.driver.mongodb.MongoDAO
import io.circe.Decoder

case class OneToManyRelationship[A](dao: MongoDAO[A], daoKey: String, useCache: Boolean = false) extends Relationship {

  override lazy val id: String = "OneToMany:%s:%s:%s:%s:%s".format(System.identityHashCode(dao.relationProvider), dao.databaseName, dao.name, dao.elementClassName, daoKey)

  def relatedRecords(value: Any): List[A] = {
    if (!useCache) {
      dao.find(daoKey, value).resultList()
    }
    else {
      val key = "%s_%s".format(id, value)
      getCachedValueOption[List[A]](key).getOrElse {
        val loaded = dao.find(daoKey, value).resultList()
        addCachedValue(key, loaded)
        loaded
      }
    }
  }

}
