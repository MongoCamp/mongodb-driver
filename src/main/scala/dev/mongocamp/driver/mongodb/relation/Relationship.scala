package dev.mongocamp.driver.mongodb.relation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.relation.RelationCache._
import dev.mongocamp.driver.mongodb.MongoDAO

abstract class Relationship {
  /** Prefix of all cache keys of this relationship. Subclasses should override it with a stable, kind-specific value. */
  def id: String = hashCode().toString

  def removeFromCache(value: Any): Unit = {
    val key = "%s_%s".format(id, value)
    removeCachedValue(key)
  }
}
