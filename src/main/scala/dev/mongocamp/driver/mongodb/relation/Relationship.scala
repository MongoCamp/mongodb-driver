package dev.mongocamp.driver.mongodb.relation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.relation.RelationCache._
import dev.mongocamp.driver.mongodb.MongoDAO

abstract class Relationship {
  /** Prefix of all cache keys of this relationship. Subclasses should override it with a stable, kind-specific value. */
  def id: String = hashCode().toString

  /** The cache key of a looked up value: the relationship id, the class of the value (1 and "1" differ) and the value, null is allowed. */
  protected def cacheKey(value: Any): String =
    s"${id}_${Option(value).map(_.getClass.getName).getOrElse("null")}_$value"

  def removeFromCache(value: Any): Unit = removeCachedValue(cacheKey(value))
}
