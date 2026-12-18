package dev.mongocamp.driver.mongodb.bson

import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicLong

object ClassUtil {

  // counts cache misses (one reflection per class), used as a test seam
  private[bson] val reflectionLookups = new AtomicLong(0)

  private val fieldCache = new ClassValue[Array[Field]] {
    override protected def computeValue(clazz: Class[_]): Array[Field] = {
      reflectionLookups.incrementAndGet()
      val fields = clazz.getDeclaredFields
      fields.foreach(_.setAccessible(true))
      fields
    }
  }

  /** The declared fields of the class in declaration order, reflected once per class. The returned array is shared and must not be modified. */
  private[bson] def cachedFields(clazz: Class[_]): Array[Field] = fieldCache.get(clazz)

  /** Names and values of the declared fields in declaration order. */
  private[bson] def members(v: AnyRef): Array[(String, Any)] = {
    val fields = cachedFields(v.getClass)
    val result = new Array[(String, Any)](fields.length)
    var i      = 0
    while (i < fields.length) {
      val field = fields(i)
      result(i) = (field.getName, field.get(v))
      i += 1
    }
    result
  }

  def membersToMap(v: AnyRef): Map[String, Any] = members(v).toMap
}
