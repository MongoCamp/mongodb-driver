package dev.mongocamp.driver.mongodb.relation

import dev.mongocamp.driver.mongodb.relation.RelationCache.addCachedValue
import dev.mongocamp.driver.mongodb.relation.RelationCache.getCachedValueOption
import dev.mongocamp.driver.mongodb.GenericObservable
import dev.mongocamp.driver.mongodb.MongoDAO
import io.circe.Decoder

case class OneToOneRelationship[A](dao: MongoDAO[A], daoKey: String, useCache: Boolean = false) extends Relationship {

  override lazy val id: String = "OneToOne:%s:%s:%s:%s:%s".format(System.identityHashCode(dao.relationProvider), dao.databaseName, dao.name, dao.elementClassName, daoKey)

  def relatedRecord(value: Any): Option[A] = {
    if (!useCache) {
      dao.find(daoKey, value).resultOption()
    }
    else {
      val key = "%s_%s".format(id, value)
      getCachedValueOption[Option[A]](key).getOrElse {
        val loaded = dao.find(daoKey, value).resultOption()
        addCachedValue(key, loaded)
        loaded
      }
    }
  }

}
