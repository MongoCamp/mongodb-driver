package dev.mongocamp.driver.mongodb.relation

object RelationCache extends RelationCaching {
  @volatile var relationCaching: RelationCaching = new BoundedTtlRelationCache

  override def addCachedValue(key: String, value: AnyRef): Unit =
    relationCaching.addCachedValue(key, value)

  override def getCachedValue[B <: AnyRef](key: String): B =
    relationCaching.getCachedValue[B](key)

  override def getCachedValueOption[B <: AnyRef](key: String): Option[B] =
    relationCaching.getCachedValueOption[B](key)

  override def hasCachedValue(key: String): Boolean =
    relationCaching.hasCachedValue(key)

  override def removeCachedValue(key: String): Unit =
    relationCaching.removeCachedValue(key)
}
