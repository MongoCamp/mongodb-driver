package dev.mongocamp.driver.mongodb.relation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.relation.RelationCache._
import dev.mongocamp.driver.mongodb.MongoDAO

abstract class Relationship {
  def dao: MongoDAO[_]

  def daoKey: String

  lazy val id: String = "%s:%s:%s".format(dao.databaseName, dao.name, daoKey)

  def removeFromCache(value: Any): Unit = {
    val key = "%s_%s".format(id, value)
    removeCachedValue(key)
  }
}
