package dev.mongocamp.driver.mongodb.bson

import org.bson.BsonDocument
import scala.jdk.CollectionConverters._

object BsonLazyValSuite {
  final case class WithLazy(a: Int, b: String) {
    lazy val computed: Int = a * 2
  }

  final case class WithLazyAndBodyVal(a: Int) {
    val inBody: String     = "body" + a
    lazy val computed: Int = a * 2
    lazy val text: String  = "text" + a
  }

  final case class Holder(name: String, inner: WithLazy)

  class PlainWithLazy(x: Int) {
    val doubled: Int      = x * 2
    lazy val tripled: Int = x * 3
  }

  final case class WithDollarField(`$date`: String, other: Int)

  final case class WithTransientLazy(a: Int) {
    @transient lazy val cached: Int = a + 1
  }

  class Outer {
    val label: String = "outer"
    class Inner {
      val value: Int = 3
    }
  }

  trait LazyTrait {
    lazy val fromTrait: Int = 1
  }

  final case class WithTraitLazy(a: Int) extends LazyTrait

  final case class OnlyLazy() {
    lazy val value: Int = 1
  }

  class PlainOnlyLazy {
    lazy val value: Int = 1
  }

  case object CaseObjectWithVal {
    val value: Int = 5
  }

  object ObjectWithLazy {
    val value: Int          = 1
    lazy val lazyValue: Int = 2
  }
}

class BsonLazyValSuite extends munit.FunSuite {
  import BsonLazyValSuite._

  private def document(value: AnyRef): BsonDocument = BsonConverter.toBson(value).asDocument()

  private def keys(value: AnyRef): Set[String] = document(value).keySet().asScala.toSet

  test("case class with a lazy val that is not evaluated converts to the constructor fields only") {
    val doc = document(WithLazy(4, "x"))
    assertEquals(doc.keySet().asScala.toSet, Set("a", "b"))
    assertEquals(doc.getInt32("a").getValue, 4)
    assertEquals(doc.getString("b").getValue, "x")
  }

  test("case class with a lazy val that is evaluated converts to the same document") {
    val value = WithLazy(4, "x")
    val doc   = document(value)
    assertEquals(value.computed, 8)
    assertEquals(document(value), doc)
    assertEquals(keys(value), Set("a", "b"))
  }

  test("a lazy val is not stored: no lazy holder, bitmap or dollar fields in the document") {
    val value = WithLazyAndBodyVal(3)
    List(document(value), { value.computed; value.text; document(value) }).foreach {
      doc =>
        assertEquals(doc.keySet().asScala.toSet, Set("a", "inBody"))
    }
  }

  test("a field with a dollar in its name is a user field and stays in the document") {
    val doc = document(WithDollarField("d", 1))
    assertEquals(doc.keySet().asScala.toSet, Set("$date", "other"))
    assertEquals(doc.getString("$date").getValue, "d")
  }

  test("a transient lazy val is not stored") {
    val value = WithTransientLazy(1)
    List(document(value), { value.cached; document(value) }).foreach {
      doc => assertEquals(doc.keySet().asScala.toSet, Set("a"))
    }
  }

  test("the outer reference of an inner class is not stored") {
    val outer = new Outer
    val doc   = document(new outer.Inner)
    assertEquals(doc.keySet().asScala.toSet, Set("value"))
  }

  test("normal body vals are still stored next to a lazy val") {
    // the constructor parameter x is used in the body and stays a field (existing behaviour), only the lazy val is dropped
    val doc = document(new PlainWithLazy(5))
    assertEquals(doc.keySet().asScala.toSet, Set("x", "doubled"))
    assertEquals(doc.getInt32("doubled").getValue, 10)
  }

  test("nested case class with a lazy val converts") {
    val doc = document(Holder("h", WithLazy(1, "in")))
    assertEquals(doc.keySet().asScala.toSet, Set("name", "inner"))
    assertEquals(doc.getDocument("inner").keySet().asScala.toSet, Set("a", "b"))
  }

  test("object with a lazy val stores the val but neither module nor lazy holder") {
    val value = ObjectWithLazy
    List(document(value), { value.lazyValue; document(value) }).foreach {
      doc => assertEquals(doc.keySet().asScala.toSet, Set("value"))
    }
  }

  test("static fields are not stored for a Java class") {
    val doc = document(new JavaWithStatic("n", 2))
    assertEquals(doc.keySet().asScala.toSet, Set("name", "size"))
  }

  test("a lazy val of a trait mixed into a case class is not stored") {
    val value = WithTraitLazy(1)
    List(document(value), { value.fromTrait; document(value) }).foreach {
      doc => assertEquals(doc.keySet().asScala.toSet, Set("a"))
    }
  }

  test("a non static inner Java class does not store the outer reference") {
    val inner = new JavaWithInner().inner(4)
    inner.outerLabel()
    assertEquals(keys(inner), Set("size"))
  }

  test("a case object keeps its vals") {
    assertEquals(keys(CaseObjectWithVal), Set("value"))
  }

  test("an object without Product whose fields are all skipped converts to an empty document") {
    val value = new PlainOnlyLazy
    List(document(value), { value.value; document(value) }).foreach {
      doc => assertEquals(doc.keySet().asScala.toSet, Set.empty[String])
    }
  }

  test("a case class with only a lazy val converts to its name") {
    val value = OnlyLazy()
    assertEquals(BsonConverter.toBson(value), org.mongodb.scala.bson.BsonString("OnlyLazy"))
    value.value
    assertEquals(BsonConverter.toBson(value), org.mongodb.scala.bson.BsonString("OnlyLazy"))
  }

  test("the cached fields of a class are the data fields in declaration order") {
    val expected = List[(Class[?], List[String])](
      classOf[WithLazy]            -> List("a", "b"),
      classOf[WithLazyAndBodyVal]  -> List("a", "inBody"),
      classOf[PlainWithLazy]       -> List("x", "doubled"),
      classOf[WithTransientLazy]   -> List("a"),
      classOf[WithTraitLazy]       -> List("a"),
      classOf[OnlyLazy]            -> Nil,
      classOf[Outer#Inner]         -> List("value"),
      ObjectWithLazy.getClass      -> List("value"),
      classOf[JavaWithStatic]      -> List("name", "size"),
      classOf[JavaWithInner#Inner] -> List("size")
    )
    expected.foreach {
      case (clazz, names) => assertEquals(ClassUtil.cachedFields(clazz).map(_.getName).toList, names, clazz.getName)
    }
  }

  test("membersToMap does not return lazy holders or static fields") {
    assertEquals(ClassUtil.membersToMap(WithLazy(1, "x")).keySet, Set("a", "b"))
    assertEquals(ClassUtil.membersToMap(new JavaWithStatic("n", 2)).keySet, Set("name", "size"))
  }
}
