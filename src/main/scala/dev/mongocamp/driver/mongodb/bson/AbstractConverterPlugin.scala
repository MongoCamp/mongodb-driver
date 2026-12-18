package dev.mongocamp.driver.mongodb.bson

import org.bson.BsonDocument
import org.bson.BsonValue
import org.mongodb.scala.bson.BsonNull

abstract class AbstractConverterPlugin {

  /** The classes this plugin converts itself in [[toBson]]. The list is read once per plugin instance and the result is cached per class, so
    * it must be stable for the life of the instance. A plugin that changes it has to be replaced via `BsonConverter.converterPlugin`.
    */
  def customClassList: List[Class[_]] = {
    List()
  }

  private lazy val customClasses: List[Class[_]] = customClassList

  // a ClassValue holds no strong reference to the classes, so cached classes can still be unloaded with their class loader
  private val customClassCache = new ClassValue[java.lang.Boolean] {
    override def computeValue(clazz: Class[_]): java.lang.Boolean =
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

  def objectToBson(value: AnyRef): BsonValue = {
    val document = new BsonDocument()
    ClassUtil.members(value).foreach {
      case (k, v) =>
        // MODULE$ is no longer reflected, the self reference check stays for fields that point to the object itself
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

  def toBson(value: Any): BsonValue =
    value match {
      case _ =>
        BsonNull()
    }
}
