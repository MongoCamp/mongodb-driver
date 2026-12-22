package dev.mongocamp.driver.mongodb.bson

import org.bson.BsonDocument
import org.bson.BsonValue
import org.mongodb.scala.bson.BsonNull

abstract class AbstractConverterPlugin {

  /** The classes this plugin converts itself in [[toBson]]. The list is read once per plugin instance and the result is cached per class, so it must be stable
    * for the life of the instance. A plugin that changes it has to be replaced via `BsonConverter.converterPlugin`.
    */
  def customClassList: List[Class[?]] = {
    List()
  }

  private lazy val customClasses: List[Class[?]] = customClassList

  // a ClassValue holds no strong reference to the classes, so cached classes can still be unloaded with their class loader
  private val customClassCache = new ClassValue[java.lang.Boolean] {
    override def computeValue(clazz: Class[?]): java.lang.Boolean =
      java.lang.Boolean.valueOf(
        customClasses.exists(
          c => c.isAssignableFrom(clazz)
        )
      )
  }

  def hasCustomClass(v: Any): Boolean =
    if (v == null || customClasses.isEmpty) {
      false
    }
    else {
      customClassCache.get(v.getClass).booleanValue()
    }

  // the objects on the current conversion path (by identity), used to detect cyclic references
  private val conversionPath = new ThreadLocal[java.util.Set[AnyRef]] {
    override def initialValue(): java.util.Set[AnyRef] = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap[AnyRef, java.lang.Boolean]())
  }

  def objectToBson(value: AnyRef): BsonValue = {
    val path = conversionPath.get()
    if (!path.add(value)) {
      throw new IllegalArgumentException(s"Cyclic reference detected while converting ${value.getClass.getName} to BSON")
    }
    try {
      val document = new BsonDocument()
      ClassUtil.members(value).foreach {
        case (k, v) =>
          // a field that points directly to the object itself is skipped, longer cycles are detected via the path
          if (v == null || !(v.asInstanceOf[AnyRef] eq value)) {
            document.put(k, BsonConverter.toBson(v))
          }
      }
      if (document.isEmpty && value.isInstanceOf[Product]) {
        org.mongodb.scala.bson.BsonString(value.asInstanceOf[Product].productPrefix)
      }
      else {
        document
      }
    }
    finally path.remove(value)
  }

  def toBson(value: Any): BsonValue =
    value match {
      case _ =>
        BsonNull()
    }
}
