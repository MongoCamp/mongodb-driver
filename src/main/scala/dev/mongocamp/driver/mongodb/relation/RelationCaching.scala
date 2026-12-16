package dev.mongocamp.driver.mongodb.relation

trait RelationCaching {

  def addCachedValue(key: String, value: AnyRef): Unit

  def getCachedValue[B <: AnyRef](key: String): B

  def getCachedValueOption[B <: AnyRef](key: String): Option[B] =
    if (hasCachedValue(key)) Option(getCachedValue[B](key)) else None

  def hasCachedValue(key: String): Boolean

  def removeCachedValue(key: String): Unit

}
