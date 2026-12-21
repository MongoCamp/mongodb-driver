# Bson

## BSON converter

BSON converter is used for bidirectional converting of BSON data.

* Supports most Scala / Java types.
* Case class support
* Java Bean support
* pluggable

## Usage

### toBson

```scala
val result = BsonConverter.toBson(3) // result = BsonInt32(3)
```


### fromBson

```scala
val result = BsonConverter.fromBson(BsonInt32(3)) // result = 3
```

### toDocument

```scala

case class Base(int: Int, Long: Long, float: Float, double: Double, string: String, date: Date = new Date())

object Base {
  def apply(): Base = new Base(1, 2, 3, 4, "test")
}

val document = Converter.toDocument(Base())

// Document(
//    (float,BsonDouble{value=3.0}), 
//    (string,BsonString{value='test'}), 
//    (double,BsonDouble{value=4.0}), 
//    (Long,BsonInt64{value=2}), 
//    (date, BsonDateTime{value=1531166757627}), 
//    (int,BsonInt32{value=1})
// )
```

### updateDocumentValue

```scala
val updated = BsonConverter.updateDocumentValue(document, "address.zip", 12345)
```

* Works on a copy, the input document is never modified. A `BsonDocument` or `BsonArray` passed as value is copied as well, later changes to it do not affect the result.
* BSON types of all other values (Int32/Int64, Date, ObjectId, Decimal128, ...) are preserved.
* Dot notation creates missing parent documents. A parent that is `null` (`BsonNull`) is treated like a missing one and replaced by a new document.
* If a parent key exists but is neither `null` nor a document (e.g. a string, a number or an array), an `IllegalArgumentException` is thrown instead of silently replacing the value.

## Field order of reflected objects

Documents created from case classes and other objects list their fields in the order the JVM reports the declared fields (declaration order on HotSpot/OpenJDK): first the fields of the class itself, then those of its superclasses, each in that order. The fields of a class are reflected once and cached. Maps keep their iteration order.

## Converted fields of reflected objects

Only the data fields of an object are converted. These fields are skipped:

* static fields of classes that are no Scala `object` (constants of Java classes); the vals of a Scala `object` are static fields and are converted, only `MODULE$` is skipped,
* compiler-generated (synthetic) fields,
* lazy vals, including the helper fields the compiler adds for them (Scala 2.13 `bitmap$0`, `bitmap$trans$0`, Scala 3 `name$lzy1` and its handles), whether or not the lazy val has been evaluated,
* the outer reference `$outer` of inner classes.

The fields of superclasses (up to the first JDK class; a user class that extends e.g. `java.util.TimerTask` keeps only its own and user superclass fields) are converted as well; a field of a subclass wins over a superclass field with the same name. A field that points directly to the object itself is skipped. A longer cyclic reference (A contains B contains A, also through collections) throws an `IllegalArgumentException`; the same object appearing twice in sibling positions is fine. An object of a class whose fields are not accessible by reflection (e.g. JDK classes of encapsulated modules without a converter) throws an `IllegalArgumentException` naming the class.

Other names that contain a `$`, e.g. a field named `` `$date` ``, are normal fields and are converted. The exceptions are user fields whose name contains `bitmap$` or `$lzy` or is `$outer`: they are not stored.

## Document extensions

The package import `dev.mongocamp.driver.mongodb._` adds helper methods to `Document`, for example
`asPlainMap`, `asPlainJson`, `getValueOption`, `getValue`, `getStringValue`, `getLongValue`, `getIntValue`,
`getDoubleValue` and `getDateValue`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/database/DocumentExtensionsSuite.scala#document-extensions

## Plugins

A plugin lists the classes it converts itself in `customClassList`. The list is read once per plugin instance and the result is cached per class, so it must be stable for the life of the plugin instance. A plugin that changes it has to be replaced via `BsonConverter.converterPlugin`.

### Example
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/bson/JodaConverterPlugin.scala
