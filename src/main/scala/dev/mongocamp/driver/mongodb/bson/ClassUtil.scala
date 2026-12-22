package dev.mongocamp.driver.mongodb.bson

import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicLong

object ClassUtil {

  // counts cache misses (one reflection per class), used as a test seam
  private[bson] val reflectionLookups = new AtomicLong(0)

  private val fieldCache = new ClassValue[Array[Field]] {
    override protected def computeValue(clazz: Class[?]): Array[Field] = {
      reflectionLookups.incrementAndGet()
      // the fields of the class first, then those of the superclasses up to Object; a field of a subclass wins over a superclass field with the same name
      val fields            = scala.collection.mutable.LinkedHashMap.empty[String, Field]
      var current: Class[?] = clazz
      // the walk stops at the first platform class (JDK classes of encapsulated modules cannot be reflected), the class itself is always reflected
      while (current != null && current != classOf[Object] && ((current eq clazz) || !isPlatformClass(current))) {
        declaredDataFields(current).foreach(
          field => fields.getOrElseUpdate(field.getName, field)
        )
        current = current.getSuperclass
      }
      val result = fields.values.toArray
      try result.foreach(_.setAccessible(true))
      catch {
        case e @ (_: java.lang.reflect.InaccessibleObjectException | _: SecurityException) =>
          throw new IllegalArgumentException(s"The fields of ${clazz.getName} are not accessible and cannot be converted to BSON: ${e.getMessage}", e)
      }
      result
    }
  }

  private def isPlatformClass(clazz: Class[?]): Boolean = {
    val loader = clazz.getClassLoader
    loader == null || loader == ClassLoader.getPlatformClassLoader
  }

  private def declaredDataFields(clazz: Class[?]): Array[Field] = {
    val declared = clazz.getDeclaredFields
    // a Scala object keeps its vals in static fields, so statics are only skipped for classes that are no Scala module
    val isModule = declared.exists(
      field => field.getName == "MODULE$" && Modifier.isStatic(field.getModifiers) && field.getType == clazz
    )
    // Scala 2.13 puts the bitmap, the lazy val field and its name$lzycompute method into the same class: the methods are only needed then
    // (and are not touched otherwise, as reflecting them can fail for methods with optional dependencies in their signature)
    val methodNames =
      if (declared.exists(_.getName.contains("bitmap$"))) clazz.getDeclaredMethods.map(_.getName).toSet else Set.empty[String]
    declared.filter(
      field => !isSkipped(field, isModule, methodNames)
    )
  }

  // Compiler-generated fields are no data of the object: synthetic fields, the outer reference of inner classes, MODULE$ and Scala 3 OFFSET$ fields,
  // lazy val holders (Scala 3 name$lzy1) and bitmaps (bitmap$0, bitmap$trans$0, Scala 3.0 - 3.2 0bitmap$1).
  // A Scala 2.13 lazy val keeps its value in a field with the plain name, recognised by the private method name$lzycompute.
  // Static fields (e.g. Java constants) are skipped unless the class is a Scala object, whose vals are static fields.
  // Other names with a $ (e.g. a case class field `$date`) are user fields and stay.
  private def isSkipped(field: Field, isModule: Boolean, methodNames: Set[String]): Boolean = {
    val name = field.getName
    (!isModule && Modifier.isStatic(field.getModifiers)) || field.isSynthetic || name == "MODULE$" || name.startsWith("OFFSET$") || name.contains("bitmap$") ||
    name.contains("$lzy") || name == "$outer" || methodNames.contains(name + "$lzycompute")
  }

  /** The declared data fields of the class (no synthetic or lazy val fields, no statics except the vals of Scala objects) in declaration order, reflected once
    * per class. The returned array is shared and must not be modified.
    */
  private[bson] def cachedFields(clazz: Class[?]): Array[Field] = fieldCache.get(clazz)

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
