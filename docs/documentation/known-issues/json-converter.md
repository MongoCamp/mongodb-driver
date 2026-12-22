# Known Issues - Json Converter

## Scala 2
Under scala 2 the json converter have some issues with the json parser and the Any Class in `toJson` Method and needs an explicit cast to `Any`. Circe does not support this format by default.

For scala 3 you can ignore this issue.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/json/JsonConversionSuite.scala#known-issue-any-format{scala}

## Values without Json format
`encodeAnyToJson` (used by `AnyCodec` and for `Map[String, Any]` and `Document` values) converts

* `Enumeration` values and Scala 3 `enum` values without parameters to their name, e.g. `"ACTIVE"`
* raw BSON values (`BsonDocument`, `BsonArray`, scalar `BsonValue`), the mutable `Document`, `java.util.Map` (also `org.bson.Document`), `java.util.Collection`, arrays and `Decimal128` to the matching JSON value (object, array, number, string, boolean or null). Up to 3.3.7 a raw BSON value, a `java.util.Map`, `Collection`, array or `Decimal128` was its `toString` text and a mutable `Document` was `{"underlying": "<toString>"}`.
* values of other unknown types to their `toString` value. Among the raw BSON values these are MinKey, MaxKey, Undefined, DBPointer, JavaScript (also with scope), Symbol, binary that is no UUID (or a UUID subtype with a wrong length), Timestamp and regular expression (a conversion would lose the increment or the options).
* a self-containing `java.util.Map`, `Collection` or array is rejected with an `IllegalArgumentException` (instead of a `StackOverflowError`)
* keys of a `java.util.Map` that are equal after `String.valueOf` are merged, the last one wins

Inside a `Document` (the `BsonJson` path) a `BsonTimestamp` is converted to the date of its seconds (unsigned), the increment is lost. A regular expression is written as its pattern without the options. A UUID binary of the wrong length throws a `BSONException` (`BsonInvalidOperationException` or `BsonSerializationException`) there, and a binary without a UUID subtype becomes a JSON array of numbers (the format of circe's default `Array[Byte]` decoder). `Array[Byte]` is written the same way, so a case class with a binary field can be read back. The conversion of a timestamp to a date is not new (3.3.7 read the seconds as milliseconds); only reading the seconds as unsigned is new in 4.0.0. The other cases are not new either.

`decodeFromJson` has no type information, so an `Enumeration` value is decoded as `String`.

## Key order
From 4.0.0 `encodeAnyToJson` lists the keys of a case class in declaration order and the keys of a `Map` in the iteration order of the map (a `ListMap` keeps its insertion order, a plain `Map` of more than four entries has no defined order). This applies to `toJson` of `Any` and `Map[String, Any]` values (and case classes inside them), to `AnyCodec`, `MapStringAnyCodec` and to the parameters of `MongoPreparedStatement`. Up to 3.3.7 the keys were listed in hash order. The JSON content is the same, JSON object key order is not semantic, but the text differs, so do not compare JSON strings of these values.

`toJson[A](a)` of a typed case class uses the derived circe encoder and listed the fields in declaration order in 3.3.7 already. A `Document` keeps the key order of the document, also inside arrays and when it is a value of an `Any` or `Map[String, Any]`. Up to 3.3.7 `toJson(document)` listed the keys in hash order.

## Decimal128 NaN and infinity
A `Decimal128` of `NaN`, `Infinity` or `-Infinity` has no `BigDecimal`. `toJson` and `encodeAnyToJson` write it as the string `"NaN"`, `"Infinity"` or `"-Infinity"` (up to 3.3.7 they threw an `ArithmeticException`). A typed read of such a field into a number fails with a decoding error, use a `String` field for it. `BsonConverter.fromBson` and `BsonConverter.asMap` still throw an `ArithmeticException` for these values. A negative zero `Decimal128` is read as a zero `BigDecimal` with the scale of the value; the sign is lost (a `BigDecimal` has no negative zero), so writing it back stores `0`.

## Document fields lose BSON types
A `Document` field (also `List[Document]` and `Option[Document]`) of a case class is decoded from the JSON the library writes, a JSON object. The old form, a JSON string that contains the document, still decodes. An invalid string, a document nested deeper than 100 levels or any other JSON value is a decoding error (`MongoCampDecodingException` in a `MongoDAO`). The JSON has no type tags, so the BSON types are not restored, and writing such a model back (`insertOne`, `replaceOne`) stores the changed types:

* ObjectId and dates are strings (`"507f1f77bcf86cd799439011"`, `"1970-01-01T00:00:00Z"`), so they are `BsonString` in the decoded `Document` and stay strings when written back.
* A `Decimal128` of `NaN`, `Infinity` or `-Infinity` is written as a string (see above) and read as a `BsonString`.
* Keys like `$oid` or `$date` are plain keys in the object form and are never read as extended JSON. The old string form is parsed as before (3.3.7), so it still reads extended JSON.

A number is mapped by its text:

| JSON text | BSON type |
| --- | --- |
| without `.`, `e`, `E`, fits an `Int` | `Int32` (an `Int64` with a small value reads back as `Int32`) |
| without `.`, `e`, `E`, fits a `Long` | `Int64` |
| without `.`, `e`, `E`, beyond a `Long` | `Decimal128`, rounded to 34 digits (`Double` if the exponent is out of range) |
| with `.`, `e` or `E` and `Double.toString` of the value is exactly that text (`2.0`, `1.5`, `1.5E300`, `-0.0`) | `Double` |
| any other text with `.`, `e` or `E` (`1.50`, `1E+3`, `1e-400`, `1.5e300`) | `Decimal128`, rounded to 34 digits (`Double` if the exponent is out of range) |
| a value that is infinite as a `Double` (`1e400`) | decoding error |

Every `Double` the library writes reads back as a `Double` (`BsonDouble` is written with the text of `Double.toString`), also `2.0`. A `Decimal128` is written as a JSON number and read back by its text: `1.50` and `1E+3` stay `Decimal128`, but `12` becomes `Int32` and `1.5` becomes `Double` (digits beyond the precision of a `Double` are lost). Read and write a field with exact BSON types only through the `Document` of the collection (`MongoDAO[Document]`).

## Implicit AnyCodec
`CirceCodecs` has an implicit `Codec[Any]` (`AnyCodec`). Under Scala 3 it can be chosen instead of the encoder of a field type, e.g. for a `Status.Value` field in a sttp request body. To use only your own encoders, override it with a non implicit value in your schema:

```scala
override lazy val AnyCodec: Codec[Any] = Codec.from(Decoder.decodeJson.map(decodeFromJson), Encoder.instance[Any](encodeAnyToJson(_)))
```
