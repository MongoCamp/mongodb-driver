package dev.mongocamp.driver.mongodb.bson

import dev.mongocamp.driver.mongodb.database.Secret
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import java.util.Date
import java.util.UUID
import org.bson.BsonBinarySubType
import org.bson.UuidRepresentation
import org.joda.time.ReadableInstant
import org.mongodb.scala.bson._
import org.mongodb.scala.bson.BsonArray.fromIterable
import org.mongodb.scala.Document
import scala.collection.mutable
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._
import scala.util.matching.Regex

object BsonConverter {

  private def bigIntegerToBson(v: BigInteger): BsonValue =
    if (v.bitLength < 64) BsonInt64(v.longValue())
    else {
      val decimal = new java.math.BigDecimal(v)
      val exact   = decimal.round(java.math.MathContext.DECIMAL128).compareTo(decimal) == 0
      // after removing trailing zeros the coefficient has at most 34 digits; the value has to fit below 10^6145 (exponent at most 6111 after padding the coefficient)
      val stripped = decimal.stripTrailingZeros()
      if (!exact || stripped.precision - stripped.scale > 6145) {
        throw new IllegalArgumentException(
          s"BigInt/BigInteger value cannot be stored exactly as BSON Decimal128 (at most 34 significant digits, exponent at most 6111), it has ${v.abs.toString.length} digits"
        )
      }
      new org.bson.BsonDecimal128(new org.bson.types.Decimal128(decimal))
    }

  // bigDecimalValue throws an ArithmeticException for NaN, the infinities and every negative zero (a java.math.BigDecimal has no sign for zero).
  // A negative zero becomes a zero with the scale of the value (the text keeps the exponent: -0.000 has scale 3, -0E+3 has scale -3), the sign is dropped.
  private[mongodb] def decimalToBigDecimal(value: org.bson.types.Decimal128): java.math.BigDecimal = {
    if (value.isNegative && !value.isNaN && !value.isInfinite) {
      try value.bigDecimalValue()
      catch {
        case _: ArithmeticException => new java.math.BigDecimal(value.toString)
      }
    }
    else value.bigDecimalValue()
  }
  val DocumentKeyDivider = "."

  def hasRelation(key: String): Boolean = key.indexOf(DocumentKeyDivider) != -1

  def relationKey(key: String): String = key.substring(0, key.indexOf(DocumentKeyDivider))

  def newKeyFromRelation(key: String): String = key.substring(key.indexOf(DocumentKeyDivider) + 1)

  def lastKeyFromRelation(key: String): String = key.substring(key.lastIndexOf(DocumentKeyDivider) + 1)

  def documentValueOption(document: Document, key: String): Option[Any] = {
    if (hasRelation(key)) {
      val newKey   = newKeyFromRelation(key)
      val relation = relationKey(key)

      val relationValue = if (document.contains(relation)) documentValueOption(document, relation) else None
      relationValue match {
        case Some(related: Document) => documentValueOption(related, newKey)
        case _                       => None
      }
    }
    else if (document.contains(key)) {
      Some(fromBson(document(key)))
    }
    else {
      None
    }
  }

  /** Sets a (possibly nested, dot separated) key on a copy of the document. Existing BSON types are preserved, missing parent documents are created, a `null`
    * parent is treated like a missing one. If a parent key exists but is neither null nor a document an [[IllegalArgumentException]] is thrown, so no data is
    * silently dropped. The input document is never modified.
    */
  def updateDocumentValue(document: Document, key: String, value: Any): Document = {
    val copy = document.toBsonDocument.clone()
    updateBsonDocument(copy, key, detach(toBson(value)))
    Document(copy)
  }

  // documents and arrays handed in by the caller are copied, so later changes on the caller's side do not reach the result
  private def detach(value: BsonValue): BsonValue =
    value match {
      case d: org.bson.BsonDocument => d.clone()
      case a: org.bson.BsonArray    => a.clone()
      case other                    => other
    }

  private def updateBsonDocument(document: org.bson.BsonDocument, key: String, value: BsonValue): Unit =
    if (hasRelation(key)) {
      val relation = relationKey(key)
      val newKey   = newKeyFromRelation(key)
      val child    =
        if (document.containsKey(relation) && !document.get(relation).isNull) {
          val existing = document.get(relation)
          if (!existing.isDocument) {
            throw new IllegalArgumentException(s"Cannot set '$key': '$relation' exists and is not a document (${existing.getBsonType})")
          }
          existing.asDocument()
        }
        else {
          val created = new org.bson.BsonDocument()
          document.put(relation, created)
          created
        }
      updateBsonDocument(child, newKey, value)
    }
    else {
      document.put(key, value)
    }

  @volatile var converterPlugin: AbstractConverterPlugin = new BaseConverterPlugin()

  def toBson(value: Any): BsonValue = convert(value, new java.util.IdentityHashMap[AnyRef, AnyRef]())

  // containers that are currently being converted (identity based): meeting one of them again is a cycle, which would end in a StackOverflowError
  private def guarded(container: AnyRef, visiting: java.util.IdentityHashMap[AnyRef, AnyRef])(body: => BsonValue): BsonValue = {
    if (visiting.containsKey(container)) {
      throw new IllegalArgumentException(s"Cannot convert a cyclic structure to BSON: a ${container.getClass.getName} contains itself (directly or indirectly)")
    }
    visiting.put(container, container)
    try body
    finally visiting.remove(container)
  }

  private def convert(value: Any, visiting: java.util.IdentityHashMap[AnyRef, AnyRef]): BsonValue =
    value match {
      case bsonValue: BsonValue => bsonValue
      case _: Secret            => BsonString(Secret.Mask)
      case option: Option[Any]  =>
        if (option.isDefined) {
          convert(option.get, visiting)
        }
        else {
          BsonNull()
        }
      case v: Any if converterPlugin.hasCustomClass(v) =>
        converterPlugin.toBson(v)
      case b: Boolean                       => BsonBoolean(b)
      case s: String                        => BsonString(s)
      case c: Char                          => BsonString(c.toString)
      case bytes: Array[Byte]               => BsonBinary(bytes)
      case r: Regex                         => BsonRegularExpression(r)
      case uuid: UUID                       => BsonString(uuid.toString)
      case d: Date                          => BsonDateTime(d)
      case ri: ReadableInstant              => BsonDateTime(ri.getMillis)
      case ld: org.joda.time.LocalDate      => BsonDateTime(ld.toDateTimeAtStartOfDay.getMillis)
      case ldt: org.joda.time.LocalDateTime => BsonDateTime(ldt.toDateTime.getMillis)
      case dt: org.joda.time.Duration       => BsonString(scala.concurrent.duration.Duration(dt.getMillis, TimeUnit.MILLISECONDS).toString)
      case d: Duration                      => BsonString(d.toString)
      case ld: LocalDate                    => BsonDateTime(ld.atStartOfDay(ZoneId.systemDefault()).toInstant.toEpochMilli)
      case ldt: LocalDateTime               => BsonDateTime(ldt.atZone(ZoneId.systemDefault()).toInstant.toEpochMilli)
      case instant: Instant                 => BsonDateTime(instant.toEpochMilli)
      case zdt: ZonedDateTime               => BsonDateTime(zdt.toInstant.toEpochMilli)
      case odt: OffsetDateTime              => BsonDateTime(odt.toInstant.toEpochMilli)
      case v @ (_: java.time.LocalTime | _: java.time.OffsetTime | _: java.time.Duration | _: java.time.Period | _: java.time.Year | _: java.time.YearMonth |
          _: java.time.MonthDay | _: ZoneId) =>
        BsonString(v.toString)
      case v @ (_: org.joda.time.LocalTime | _: org.joda.time.Period | _: org.joda.time.DateTimeZone | _: org.joda.time.YearMonth |
          _: org.joda.time.MonthDay) =>
        BsonString(v.toString)
      case t: Throwable =>
        // reflective conversion of JDK internals fails on modern JVMs, so only keep the readable parts
        val message: BsonValue = Option(t.getMessage)
          .map(
            m => BsonString(m): BsonValue
          )
          .getOrElse(BsonNull())
        // an exception read back from the sync log keeps the class name it was stored with
        val className = t match {
          case stored: HasStoredClassName => stored.className.getOrElse(t.getClass.getName)
          case _                          => t.getClass.getName
        }
        BsonDocument("message" -> message, "className" -> BsonString(className))
      case oid: ObjectId                   => BsonObjectId(oid)
      case b: Byte                         => BsonInt32(b.toInt)
      case s: Short                        => BsonInt32(s.toInt)
      case i: Int                          => BsonInt32(i)
      case l: Long                         => BsonInt64(l)
      case bi: BigInt                      => bigIntegerToBson(bi.bigInteger)
      case bi: BigInteger                  => bigIntegerToBson(bi)
      case d: Double                       => BsonDouble(d)
      case f: Float                        => BsonDouble(f)
      case bd: BigDecimal                  => BsonDecimal128(bd)
      case bd: java.math.BigDecimal        => BsonDecimal128(bd)
      case d: org.bson.types.Decimal128    => new org.bson.BsonDecimal128(d)
      case b: org.bson.types.Binary        => new org.bson.BsonBinary(b.getType, b.getData)
      case t: org.bson.types.BSONTimestamp => new org.bson.BsonTimestamp(t.getTime, t.getInc)
      case _: org.bson.types.MinKey        => new org.bson.BsonMinKey()
      case _: org.bson.types.MaxKey        => new org.bson.BsonMaxKey()
      case s: org.bson.types.Symbol        => new org.bson.BsonSymbol(s.getSymbol)
      case c: org.bson.types.CodeWithScope =>
        new org.bson.BsonJavaScriptWithScope(
          c.getCode,
          Option(c.getScope)
            .map(
              scope => toBson(scope).asDocument()
            )
            .getOrElse(new org.bson.BsonDocument())
        )
      case c: org.bson.types.Code => new org.bson.BsonJavaScript(c.getCode)
      case doc: Document          => BsonDocument(doc)
      case e: java.lang.Enum[_]   => BsonString(e.name())
      // also values of Enumeration subclasses that extend Val
      case v: Enumeration#Value            => BsonString(v.toString)
      case map: scala.collection.Map[_, _] =>
        guarded(map, visiting) {
          val doc = new org.bson.BsonDocument()
          map.foreach {
            case (key, v) => doc.put(key.toString, convert(v, visiting))
          }
          doc
        }
      case map: java.util.Map[_, _] =>
        guarded(map, visiting) {
          val doc = new org.bson.BsonDocument()
          map.entrySet().asScala.foreach {
            entry => doc.put(entry.getKey.toString, convert(entry.getValue, visiting))
          }
          doc
        }
      case it: Iterable[Any] =>
        guarded(it, visiting) {
          fromIterable(
            it.map(
              v => convert(v, visiting)
            )
          )
        }
      // java.util.List, java.util.Set and every other java.util.Collection
      case collection: java.util.Collection[_] =>
        guarded(collection, visiting) {
          fromIterable(
            collection.asScala.map(
              v => convert(v, visiting)
            )
          )
        }
      // Array[Byte] is handled above as binary, all other arrays are stored like a Seq
      case array: Array[_] =>
        guarded(array, visiting) {
          fromIterable(
            array.toSeq.map(
              v => convert(v, visiting)
            )
          )
        }
      case v: AnyRef => converterPlugin.objectToBson(v)
      case _         =>
        BsonNull()
    }

  def fromBson(value: BsonValue): Any = {
    value match {
      case b: BsonBoolean                                                               => b.getValue
      case s: BsonString                                                                => s.getValue
      case uuid: BsonBinary if uuid.getType == BsonBinarySubType.UUID_STANDARD.getValue => uuid.asUuid()
      case uuid: BsonBinary if uuid.getType == BsonBinarySubType.UUID_LEGACY.getValue   => uuid.asUuid(UuidRepresentation.JAVA_LEGACY)
      case bytes: BsonBinary                                                            => bytes.getData
      case r: BsonRegularExpression                                                     => r.getPattern
      case d: BsonDateTime                                                              => new Date(d.getValue)
      case d: BsonTimestamp                                                             => new Date(Integer.toUnsignedLong(d.getTime) * 1000L)
      case oid: BsonObjectId                                                            => oid.getValue
      case i: BsonInt32                                                                 => i.getValue
      case l: BsonInt64                                                                 => l.getValue
      case d: BsonDouble                                                                => d.doubleValue()
      case d: BsonDecimal128                                                            => new scala.math.BigDecimal(decimalToBigDecimal(d.getValue))
      case doc: BsonDocument                                                            => Document(doc)
      case array: BsonArray                                                             =>
        array.getValues.asScala.toList.map(
          v => fromBson(v)
        )
      case n: BsonNull => null
      case _           => value
    }
  }

  def asMap(document: Document): Map[String, Any] = {
    val result = new mutable.HashMap[String, Any]()
    document.keySet.foreach {
      key =>
        val value = fromBson(document(key))

        value match {
          case d: Document =>
            result.+=(key -> asMap(d))
          case ld: List[Any] =>
            result.+=(
              key -> ld.map(
                d => {
                  if (d.isInstanceOf[Document]) {
                    asMap(d.asInstanceOf[Document])
                  }
                  else {
                    d
                  }
                }
              )
            )
          case _ =>
            result.+=(key -> value)
        }
    }
    result.toMap
  }

  def asMapList(documents: List[Document]): List[Map[String, Any]] = {
    val result = new mutable.ArrayBuffer[Map[String, Any]]()
    documents.foreach(
      document => result.+=(asMap(document))
    )
    result.toList
  }

}
