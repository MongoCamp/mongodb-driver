package dev.mongocamp.driver.mongodb.json

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import io.circe.Json
import java.time.ZoneId
import java.util.UUID
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import org.bson.BsonBinary
import org.bson.BsonBinarySubType
import org.bson.BsonDocument
import org.bson.BsonValue
import org.bson.UuidRepresentation
import org.mongodb.scala.Document
import scala.collection.mutable
import scala.jdk.CollectionConverters._
import scala.util.Try

/** Fixtures of Task 10 (typed reads and JSON encoding). Contains NO new seams, so it compiles against the old code.
  *
  * The `ref...` functions are a COPY of the old (3.3.7) code of `BsonConverter.asMap`, `CirceConverter.encodeMapStringAny` and the container cases of
  * `CirceConverter.encodeAnyToJson` (hash order `keySet`, `indexOf` for products). They never call the code under change. Leaf conversions that Task 10 does
  * not touch use the production code: `BsonConverter.fromBson` and `CirceConverter.encodeAnyToJson` for every value that is not an `Option`, `Map`, `Seq`,
  * `Set`, product or `Document` (strings, numbers, `Date`, `ObjectId`, `UUID`, arrays of bytes, `BsonValue` fallbacks ...).
  *
  * Note: `BsonConverter.fromBson` reads a `Decimal128` negative zero as a zero `BigDecimal` since 4.0.0 (3.3.7 threw an `ArithmeticException`); the references
  * call it live and follow that.
  */
private[mongodb] object BsonJsonFixtures {

  // ---------------------------------------------------------------- copy of the old code

  /** Copy of the old `BsonConverter.asMap` (leaf conversion `fromBson` is production code, unchanged by Task 10). */
  def refAsMap(document: Document): Map[String, Any] = {
    val result = new mutable.HashMap[String, Any]()
    document.keySet.foreach {
      key =>
        val value = BsonConverter.fromBson(document(key))
        value match {
          case d: Document =>
            result.+=(key -> refAsMap(d))
          case ld: List[Any] =>
            result.+=(
              key -> ld.map(
                d => {
                  if (d.isInstanceOf[Document]) {
                    refAsMap(d.asInstanceOf[Document])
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

  /** Copy of the old `encodeMapStringAny` (hash order of `keySet`). */
  def refEncodeMapStringAny(a: Map[String, Any]): Json = {
    Json.obj(
      a.keySet
        .map(
          key => (key, refEncodeAnyToJson(a(key)))
        )
        .toList*
    )
  }

  /** Copy of the container cases of the old `encodeAnyToJson`, leaves delegate to the production code. */
  // `Document` is a case class, so the old `case product: Product` catches it before `case r: Document` (unreachable, kept as in the old code).
  // That is why a Document the old asMap did not convert encodes as {"underlying": "<BsonDocument.toString>"}.
  @annotation.nowarn
  def refEncodeAnyToJson(a: Any): Json = {
    a match {
      case option: Option[_] =>
        option
          .map(
            e => refEncodeAnyToJson(e)
          )
          .getOrElse(Json.Null)
      case m: Map[_, _] => refEncodeMapStringAny(m.asInstanceOf[Map[String, Any]])
      case seq: Seq[_]  =>
        Json.arr(
          seq.map(
            e => refEncodeAnyToJson(e)
          ): _*
        )
      case set: Set[_] =>
        Json.arr(
          set
            .map(
              e => refEncodeAnyToJson(e)
            )
            .toList: _*
        )
      case _: Enumeration#Value                                 => CirceConverter.encodeAnyToJson(a)
      case e: Product if EnumValues.isValueWithoutParameters(e) => CirceConverter.encodeAnyToJson(a)
      case product: Product                                     =>
        val productElementKeys = product.productElementNames.toList
        val fieldMap           = productElementKeys
          .map(
            key => {
              val index = productElementKeys.indexOf(key)
              (key, product.productElement(index))
            }
          )
          .toMap
        refEncodeAnyToJson(fieldMap)
      case r: Document => refEncodeAnyToJson(r.toMap)
      // binary is a JSON array of numbers since 4.0.0 (the old code wrote the toString of the byte array)
      case b: Array[Byte] =>
        Json.fromValues(
          b.iterator
            .map(
              x => Json.fromInt(x.toInt)
            )
            .toVector
        )
      // the old code had no case for raw BSON values, java collections, arrays and Decimal128: they fell back to toString (the production code converts them since 4.0.0)
      case old @ (_: org.bson.BsonValue | _: java.util.Map[?, ?] | _: java.util.Collection[?] | _: Array[?] | _: Decimal128) =>
        Json.fromString(old.toString)
      case other => CirceConverter.encodeAnyToJson(other)
    }
  }

  /** The old path of `Base.decodeDocument`: `asMap(document).asJson`. */
  def oldDocumentToJson(document: BsonDocument): Json = refEncodeMapStringAny(refAsMap(Document(document)))

  /** The old pipeline for a single leaf value: `encodeAnyToJson(fromBson(value))`. */
  def oldValueToJson(value: BsonValue): Json = refEncodeAnyToJson(BsonConverter.fromBson(value))

  /** The old path wrapped around a value: the value as the only field of a document (what a typed read sees). */
  def oldWrapped(value: BsonValue): Json = oldDocumentToJson(new BsonDocument("v", value))

  /** The production path as it is right now (the old code before Task 10, the new code afterwards). Content must be the same either way. */
  def currentDocumentToJson(document: BsonDocument): Json = CirceConverter.encodeMapStringAny(BsonConverter.asMap(Document(document)))

  // ---------------------------------------------------------------- comparison helpers

  /** Sorts the keys of every object, so two `Json` values can be compared without looking at key order. */
  def canonical(json: Json): Json =
    json.arrayOrObject(
      json,
      items => Json.fromValues(items.map(canonical)),
      obj =>
        Json.fromFields(obj.toList.sortBy(_._1).map {
          case (k, v) => (k, canonical(v))
        })
    )

  sealed trait Shape
  final case class ObjShape(fields: List[(String, Shape)]) extends Shape
  final case class ArrShape(items: List[Shape])            extends Shape
  case object LeafShape                                    extends Shape

  /** Keys in the order of the `Json` objects. */
  def jsonShape(json: Json): Shape =
    json.arrayOrObject(
      LeafShape,
      items => ArrShape(items.toList.map(jsonShape)),
      obj =>
        ObjShape(obj.toList.map {
          case (k, v) => (k, jsonShape(v))
        })
    )

  /** Keys in the order of the BSON documents (arrays and documents; binary data other than a UUID is a JSON number array (M2); everything else is a leaf). */
  def bsonShape(value: BsonValue): Shape =
    if (value.isDocument)
      ObjShape(
        value
          .asDocument()
          .entrySet()
          .asScala
          .toList
          .map(
            e => (e.getKey, bsonShape(e.getValue))
          )
      )
    else if (value.isArray) ArrShape(value.asArray().getValues.asScala.toList.map(bsonShape))
    else if (value.isBinary && !Set(BsonBinarySubType.UUID_STANDARD.getValue, BsonBinarySubType.UUID_LEGACY.getValue).contains(value.asBinary().getType))
      ArrShape(
        value
          .asBinary()
          .getData
          .toList
          .map(
            _ => LeafShape
          )
      )
    else LeafShape

  // ---------------------------------------------------------------- date decoding reference

  /** Copy of the old `javaZonedDateTimeFromString` (the `Try` chain), used for results and for the error text. */
  def refZonedFromString(s: String): java.time.ZonedDateTime = {
    Try(java.time.OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()))
      .orElse(Try(java.time.LocalDateTime.parse(s).atZone(ZoneId.systemDefault())))
      .getOrElse(java.time.LocalDate.parse(s).atStartOfDay(ZoneId.systemDefault()))
  }

  /** The message the old `stringCodec` puts into the `DecodingFailure` (`Try(decode(s)).toEither.left.map(_.getMessage)`). */
  def refDecodeMessage(s: String): Option[String] = Try(refZonedFromString(s)).failed.toOption.map(_.getMessage)

  /** The four string formats of the plan. */
  val dateFormats: List[(String, String)] =
    List("instant" -> "2024-05-01T10:00:00Z", "offset" -> "2024-05-01T10:00:00+02:00", "local date time" -> "2024-05-01T10:00:00", "local date" -> "2024-05-01")

  /** More valid strings (fractions, negative offsets, no seconds, other offsets). */
  val moreValidDates: List[String] = List(
    "2024-05-01T10:00:00.123456789+02:00",
    "2024-05-01T23:59:59-05:30",
    "2024-05-01T10:00",
    "2024-05-01T10:00:00.5",
    "1970-01-01T00:00:00Z",
    "1969-12-31T23:59:59Z",
    "2024-02-29",
    "2024-12-31T00:00:00+14:00"
  )

  /** Strings no format accepts. */
  val invalidDates: List[String] =
    List("not-a-date", "", "2024-13-01", "2024-05-01T25:00:00", "2024-05-01T10:00:00+0200", "2024-05-01 10:00:00", "2024-02-30", "20240501")

  // ---------------------------------------------------------------- classes

  /** 20 fields in a declaration order that is neither alphabetical nor hash order friendly. */
  final case class TwentyFields(
    zulu: Int,
    alpha: String,
    mike: Long,
    bravo: Double,
    yankee: Boolean,
    charlie: Option[String],
    xray: List[Int],
    delta: String,
    whiskey: Int,
    echo: Long,
    victor: Boolean,
    foxtrot: Double,
    uniform: Option[Int],
    golf: String,
    tango: List[String],
    hotel: Int,
    sierra: Long,
    india: Boolean,
    romeo: String,
    juliet: Double
  )

  val twentyFieldNames: List[String] = List(
    "zulu",
    "alpha",
    "mike",
    "bravo",
    "yankee",
    "charlie",
    "xray",
    "delta",
    "whiskey",
    "echo",
    "victor",
    "foxtrot",
    "uniform",
    "golf",
    "tango",
    "hotel",
    "sierra",
    "india",
    "romeo",
    "juliet"
  )

  def twentyFields(i: Int): TwentyFields = TwentyFields(
    zulu = i,
    alpha = s"alpha$i",
    mike = i.toLong * 1000003L,
    bravo = i / 7.0,
    yankee = i % 2 == 0,
    charlie = if (i % 3 == 0) None else Some(s"c$i"),
    xray = List(i, i + 1),
    delta = s"delta$i",
    whiskey = -i,
    echo = Long.MaxValue - i,
    victor = i % 5 == 0,
    foxtrot = -i / 3.0,
    uniform = if (i % 4 == 0) Some(i) else None,
    golf = "golf",
    tango = List("a", s"t$i"),
    hotel = i * 2,
    sierra = i.toLong,
    india = i % 7 == 0,
    romeo = s"romeo$i",
    juliet = i * 0.25
  )

  // ---------------------------------------------------------------- corpus

  private def doc(fields: (String, BsonValue)*): BsonDocument = {
    val d = new BsonDocument()
    fields.foreach {
      case (k, v) => d.append(k, v)
    }
    d
  }

  private def str(s: String)     = new org.bson.BsonString(s)
  private def int(i: Int)        = new org.bson.BsonInt32(i)
  private def long(l: Long)      = new org.bson.BsonInt64(l)
  private def dbl(d: Double)     = new org.bson.BsonDouble(d)
  private def bool(b: Boolean)   = new org.bson.BsonBoolean(b)
  private def date(ms: Long)     = new org.bson.BsonDateTime(ms)
  private def dec(s: String)     = new org.bson.BsonDecimal128(Decimal128.parse(s))
  private def arr(v: BsonValue*) = new org.bson.BsonArray(v.asJava)

  val fixedUuid: UUID = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")

  val fixedObjectId: ObjectId = new ObjectId("507f1f77bcf86cd799439011")

  /** 30 hand written documents, every type `BsonConverter.fromBson` handles plus the types that fall through to `BsonValue.toString`. */
  val corpus: Vector[(String, BsonDocument)] = Vector(
    "01 empty document" -> new BsonDocument(),
    "02 strings"        -> doc(
      "a" -> str(""),
      "b" -> str("hello"),
      "c" -> str("quote \" backslash \\ newline \n tab \t"),
      "d" -> str("umlaut \u00e4\u00f6\u00fc emoji \ud83d\ude00")
    ),
    "03 booleans" -> doc("t" -> bool(true), "f" -> bool(false)),
    "04 int32"    -> doc("zero" -> int(0), "neg" -> int(-1), "max" -> int(Int.MaxValue), "min" -> int(Int.MinValue)),
    "05 int64"    -> doc("zero" -> long(0L), "small" -> long(42L), "max" -> long(Long.MaxValue), "min" -> long(Long.MinValue)),
    "06 doubles"  -> doc(
      "a" -> dbl(1.5),
      "b" -> dbl(-0.0),
      "c" -> dbl(0.1),
      "d" -> dbl(Double.MaxValue),
      "e" -> dbl(Double.MinValue),
      "f" -> dbl(Double.MinPositiveValue),
      "g" -> dbl(1e21)
    ),
    "07 NaN and Infinity" -> doc("nan" -> dbl(Double.NaN), "inf" -> dbl(Double.PositiveInfinity), "ninf" -> dbl(Double.NegativeInfinity)),
    "08 decimal128"       -> doc("a" -> dec("1.5"), "b" -> dec("-123456789.123456789"), "c" -> dec("0"), "d" -> dec("1E+3"), "e" -> dec("0.000001")),
    "09 big decimal128"   -> doc(
      "max"    -> dec("9.999999999999999999999999999999999E+6144"),
      "min"    -> dec("-9.999999999999999999999999999999999E+6144"),
      "tiny"   -> dec("1E-6176"),
      "digits" -> dec("1234567890123456789012345678901234")
    ),
    "10 object id" -> doc("_id" -> new org.bson.BsonObjectId(fixedObjectId), "other" -> new org.bson.BsonObjectId(new ObjectId("000000000000000000000000"))),
    "11 dates around epoch" -> doc(
      "epoch"    -> date(0L),
      "minus1"   -> date(-1L),
      "plus1"    -> date(1L),
      "minusDay" -> date(-86400000L),
      "y2k"      -> date(946684800000L),
      "fraction" -> date(1714557600123L)
    ),
    "12 dates extreme" -> doc("min" -> date(Long.MinValue), "max" -> date(Long.MaxValue), "old" -> date(-62135596800000L)),
    "13 timestamp"     -> doc(
      "a" -> new org.bson.BsonTimestamp(1700000000, 5),
      "b" -> new org.bson.BsonTimestamp(0, 1),
      "c" -> new org.bson.BsonTimestamp(Int.MaxValue, 0)
    ),
    "14 null"                 -> doc("n" -> new org.bson.BsonNull(), "x" -> int(1), "m" -> new org.bson.BsonNull()),
    "15 binary generic"       -> doc("b" -> new BsonBinary(Array[Byte](1, 2, 3)), "empty" -> new BsonBinary(Array.empty[Byte])),
    "16 binary uuid standard" -> doc("u" -> new BsonBinary(fixedUuid, UuidRepresentation.STANDARD)),
    "17 binary uuid legacy"   -> doc(
      "u" -> new BsonBinary(fixedUuid, UuidRepresentation.JAVA_LEGACY),
      "c" -> new BsonBinary(fixedUuid, UuidRepresentation.C_SHARP_LEGACY)
    ),
    "18 binary other subtypes" -> doc(
      "md5"  -> new BsonBinary(BsonBinarySubType.MD5, new Array[Byte](16)),
      "user" -> new BsonBinary(0x80.toByte, Array[Byte](9, 8, 7)),
      "old"  -> new BsonBinary(BsonBinarySubType.OLD_BINARY, Array[Byte](5))
    ),
    "19 regex"           -> doc("r" -> new org.bson.BsonRegularExpression("^a.*b$", "i"), "plain" -> new org.bson.BsonRegularExpression("x")),
    "20 symbol"          -> doc("s" -> new org.bson.BsonSymbol("sym")),
    "21 min and max key" -> doc("min" -> new org.bson.BsonMinKey(), "max" -> new org.bson.BsonMaxKey()),
    "22 javascript"      -> doc(
      "js"    -> new org.bson.BsonJavaScript("function() { return 1; }"),
      "scope" -> new org.bson.BsonJavaScriptWithScope("x + 1", doc("x" -> int(1)))
    ),
    "23 db pointer and undefined" -> doc("p" -> new org.bson.BsonDbPointer("ns.coll", fixedObjectId), "u" -> new org.bson.BsonUndefined()),
    "24 nested documents" -> doc("a" -> doc("b" -> doc("c" -> doc("d" -> int(1), "e" -> doc())), "f" -> str("x")), "g" -> doc("h" -> new org.bson.BsonNull())),
    "25 array of scalars" -> doc(
      "a" -> arr(int(1), str("two"), dbl(3.5), bool(true), new org.bson.BsonNull(), long(5L), date(0L), new org.bson.BsonObjectId(fixedObjectId))
    ),
    "26 array of documents"         -> doc("a" -> arr(doc("x" -> int(1)), doc("y" -> arr(int(1), int(2))), doc(), doc("z" -> doc("w" -> str("deep"))))),
    "27 array of arrays of scalars" -> doc("a" -> arr(arr(int(1), int(2)), arr(), arr(str("x"), new org.bson.BsonNull(), dbl(Double.NaN)))),
    "28 empty array and keys"       -> doc(
      "empty"        -> arr(),
      ""             -> int(1),
      "dotted.key"   -> int(2),
      "umlaut\u00e4" -> int(3),
      "$dollar"      -> int(4),
      "z"            -> int(5),
      "a"            -> int(6),
      "m"            -> int(7),
      "b"            -> int(8),
      "y"            -> int(9),
      "c"            -> int(10),
      "x"            -> int(11)
    ),
    "29 realistic person" -> doc(
      "_id"     -> new org.bson.BsonObjectId(fixedObjectId),
      "name"    -> str("Jane Doe"),
      "age"     -> int(31),
      "balance" -> dec("1234.56"),
      "active"  -> bool(true),
      "born"    -> date(-300000000000L),
      "address" -> doc("city" -> str("Wien"), "zip" -> str("1010"), "geo" -> arr(dbl(48.2), dbl(16.37))),
      "tags"    -> arr(str("a"), str("b")),
      "nick"    -> new org.bson.BsonNull(),
      "friends" -> arr(doc("name" -> str("John"), "since" -> date(0L)), doc("name" -> str("Max"), "since" -> date(1714557600000L)))
    ),
    "30 every type in one document" -> doc(
      "string"  -> str("s"),
      "bool"    -> bool(false),
      "int"     -> int(7),
      "long"    -> long(8L),
      "double"  -> dbl(9.5),
      "nan"     -> dbl(Double.NaN),
      "decimal" -> dec("10.25"),
      "oid"     -> new org.bson.BsonObjectId(fixedObjectId),
      "date"    -> date(0L),
      "ts"      -> new org.bson.BsonTimestamp(10, 1),
      "null"    -> new org.bson.BsonNull(),
      "uuid"    -> new BsonBinary(fixedUuid, UuidRepresentation.STANDARD),
      "regex"   -> new org.bson.BsonRegularExpression("r", "m"),
      "symbol"  -> new org.bson.BsonSymbol("sy"),
      "array"   -> arr(int(1), doc("k" -> arr(int(2), arr(int(3))))),
      "doc"     -> doc("n" -> doc("m" -> long(1L)))
    )
  )

  /** Documents that the old `asMap` does not convert completely: a document inside an array inside an array stays a `Document`, which the old encoder turns
    * into `{"underlying": "<BsonDocument.toString>"}`. Kept out of the corpus on purpose: the reference path keeps this bug, `BsonJson` does not (see
    * `BsonJsonSuite`).
    */
  val quirkDocument: BsonDocument = doc("a" -> arr(arr(doc("x" -> int(1), "y" -> str("s")))))

  val quirkDocuments: List[(String, BsonDocument)] = List(
    "a document in three nested arrays"                  -> doc("a" -> arr(arr(arr(doc("x" -> int(1)))))),
    "a document with an array in an array of a document" -> doc("a" -> arr(doc("k" -> arr(arr(doc("x" -> int(1), "y" -> str("s")))))))
  )

  /** A top level array with a document inside (and one in an array inside an array). */
  val quirkArray: org.bson.BsonArray = arr(doc("x" -> int(1)), arr(doc("y" -> str("s"))))

  /** A hand written product without field names (default `productElementName` is empty), so every element gets the key `""`. */
  final class UnnamedProduct(first: Any, second: Any) extends Product with Serializable {
    override def productArity: Int            = 2
    override def productElement(n: Int): Any  = if (n == 0) first else second
    override def canEqual(that: Any): Boolean = that.isInstanceOf[UnnamedProduct]
  }

  /** `Decimal128` values the old `fromBson` cannot convert (`bigDecimalValue` throws `ArithmeticException`). */
  val unconvertibleDecimals: List[(String, org.bson.BsonDecimal128)] = List(
    "NaN"       -> new org.bson.BsonDecimal128(Decimal128.NaN),
    "Infinity"  -> new org.bson.BsonDecimal128(Decimal128.POSITIVE_INFINITY),
    "-Infinity" -> new org.bson.BsonDecimal128(Decimal128.NEGATIVE_INFINITY)
  )

  /** Decimal128 negative zeros (name, value, expected scale of the zero BigDecimal): a `java.math.BigDecimal` has no negative zero, the sign is dropped. */
  val negativeZeroDecimals: List[(String, org.bson.BsonDecimal128, Int)] = List(
    ("-0", new org.bson.BsonDecimal128(Decimal128.NEGATIVE_ZERO), 0),
    ("-0.000", new org.bson.BsonDecimal128(Decimal128.parse("-0.000")), 3),
    ("-0E+3", new org.bson.BsonDecimal128(Decimal128.parse("-0E+3")), -3)
  )

  // ---------------------------------------------------------------- generated documents

  /** 500 documents generated with a fixed seed (deterministic). Arrays nested in arrays hold scalars only (see `quirkDocument`). */
  def generatedDocuments(count: Int = 500, seed: Long = 20261217L): Vector[BsonDocument] = {
    val r = new java.util.Random(seed)
    Vector.fill(count)(genDocument(r, 0))
  }

  private val alphabet = Array("a", "b", "Z", "\"", "\\", "\n", "\u00e4", "\ud83d\ude00", " ", "1", "-", ".")

  private def genString(r: java.util.Random): String = (0 until r.nextInt(8))
    .map(
      _ => alphabet(r.nextInt(alphabet.length))
    )
    .mkString

  private def genDocument(r: java.util.Random, depth: Int): BsonDocument = {
    val d = new BsonDocument()
    (0 until (1 + r.nextInt(8))).foreach(
      _ => d.append("f" + r.nextInt(60), genValue(r, depth, inArray = false))
    )
    d
  }

  private def genScalar(r: java.util.Random): BsonValue = r.nextInt(14) match {
    case 0 => new org.bson.BsonString(genString(r))
    case 1 => new org.bson.BsonInt32(r.nextInt())
    case 2 => new org.bson.BsonInt64(r.nextLong())
    case 3 => new org.bson.BsonDouble((r.nextDouble() - 0.5) * 1e7)
    case 4 => new org.bson.BsonDouble(Array(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity, -0.0, Double.MaxValue, 0.0)(r.nextInt(6)))
    case 5 => new org.bson.BsonBoolean(r.nextBoolean())
    case 6 => new org.bson.BsonNull()
    case 7 => new org.bson.BsonDateTime(r.nextLong() % 4102444800000L)
    case 8 =>
      val bytes = new Array[Byte](12)
      r.nextBytes(bytes)
      new org.bson.BsonObjectId(new ObjectId(bytes))
    case 9 =>
      val unscaled = new java.math.BigInteger(1 + r.nextInt(100), r)
      new org.bson.BsonDecimal128(new Decimal128(new java.math.BigDecimal(if (r.nextBoolean()) unscaled else unscaled.negate(), r.nextInt(20))))
    case 10 => new org.bson.BsonTimestamp(r.nextInt(Int.MaxValue), r.nextInt(1000))
    case 11 => new BsonBinary(new UUID(r.nextLong(), r.nextLong()), UuidRepresentation.STANDARD)
    case 12 => new org.bson.BsonRegularExpression(genString(r), "i")
    case _  => new BsonBinary(Array.fill[Byte](r.nextInt(6))(r.nextInt().toByte))
  }

  private def genValue(r: java.util.Random, depth: Int, inArray: Boolean): BsonValue = {
    if (depth >= 3) genScalar(r)
    else
      r.nextInt(6) match {
        case 0 | 1 | 2 => genScalar(r)
        case 3 | 4     => genDocument(r, depth + 1)
        case _         =>
          // arrays nested in arrays hold scalars only
          val items: Vector[BsonValue] = Vector.fill(r.nextInt(5))(if (inArray) genScalar(r) else genValue(r, depth + 1, inArray = true))
          new org.bson.BsonArray(items.asJava)
      }
  }
}
