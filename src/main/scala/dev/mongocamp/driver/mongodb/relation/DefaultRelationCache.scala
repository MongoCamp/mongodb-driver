package dev.mongocamp.driver.mongodb.relation

import scala.collection.mutable

/** Unbounded, not thread-safe cache kept for source and binary compatibility. `RelationCache` now defaults to the `BoundedTtlRelationCache`. */
@deprecated("use BoundedTtlRelationCache (bounded and thread-safe)", "3.4.0")
class DefaultRelationCache extends RelationCaching {
  val cachedRelations = new mutable.HashMap[String, AnyRef]()

  def addCachedValue(key: String, value: AnyRef): Unit =
    cachedRelations.+=(key -> value)

  def getCachedValue[B <: AnyRef](key: String): B =
    cachedRelations(key).asInstanceOf[B]

  def hasCachedValue(key: String): Boolean =
    cachedRelations.contains(key)

  def removeCachedValue(key: String): Unit =
    cachedRelations.remove(key)

}
