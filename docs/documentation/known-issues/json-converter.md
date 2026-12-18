# Known Issues - Json Converter

## Scala 2
Under scala 2 the json converter have some issues with the json parser and the Any Class in `toJson` Method and needs an explicit cast to `Any`. Circe does not support this format by default.

For scala 3 you can ignore this issue.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/json/JsonConversionSuite.scala#known-issue-any-format{scala}

## Values without Json format
`encodeAnyToJson` (used by `AnyCodec` and for `Map[String, Any]` and `Document` values) converts

* `Enumeration` values and Scala 3 `enum` values without parameters to their name, e.g. `"ACTIVE"`
* raw BSON values (`BsonDocument`, `BsonArray`, scalar `BsonValue`), the mutable `Document`, `java.util.Map` (also `org.bson.Document`), `java.util.Collection`, arrays (except `Array[Byte]`) and `Decimal128` to the matching JSON value (object, array, number, string, boolean or null). Up to 3.3.7 a raw BSON value, a `java.util.Map`, `Collection`, array or `Decimal128` was its `toString` text and a mutable `Document` was `{"underlying": "<toString>"}`.
* values of other unknown types to their `toString` value. Among the raw BSON values these are MinKey, MaxKey, Undefined, DBPointer, JavaScript (also with scope), Symbol, binary that is no UUID (or a UUID subtype with a wrong length), Timestamp and regular expression (a conversion would lose the increment or the options). `Array[Byte]` is a `toString` value too.
* a self-containing `java.util.Map`, `Collection` or array is rejected with an `IllegalArgumentException` (instead of a `StackOverflowError`)
* keys of a `java.util.Map` that are equal after `String.valueOf` are merged, the last one wins

Inside a `Document` (the `BsonJson` path) a `BsonTimestamp` is still converted through `BsonConverter.fromBson`: the seconds are read as milliseconds. A regular expression is written as its pattern without the options. A UUID binary of the wrong length throws a `BSONException` (`BsonInvalidOperationException` or `BsonSerializationException`) there, and a binary without a UUID subtype becomes the text `"[B@<hash>"`. This is not new in 4.0.0.

`decodeFromJson` has no type information, so an `Enumeration` value is decoded as `String`.

## Key order
From 4.0.0 `encodeAnyToJson` lists the keys of a case class in declaration order and the keys of a `Map` in the iteration order of the map (a `ListMap` keeps its insertion order, a plain `Map` of more than four entries has no defined order). This applies to `toJson` of `Any` and `Map[String, Any]` values (and case classes inside them), to `AnyCodec`, `MapStringAnyCodec` and to the parameters of `MongoPreparedStatement`. Up to 3.3.7 the keys were listed in hash order. The JSON content is the same, JSON object key order is not semantic, but the text differs, so do not compare JSON strings of these values.

`toJson[A](a)` of a typed case class uses the derived circe encoder and listed the fields in declaration order in 3.3.7 already. A `Document` keeps the key order of the document, also inside arrays and when it is a value of an `Any` or `Map[String, Any]`. Up to 3.3.7 `toJson(document)` listed the keys in hash order.

## Decimal128 NaN and infinity
A `Decimal128` of `NaN`, `Infinity` or `-Infinity` has no `BigDecimal`. `toJson` and `encodeAnyToJson` write it as the string `"NaN"`, `"Infinity"` or `"-Infinity"` (up to 3.3.7 they threw an `ArithmeticException`). A typed read of such a field into a number fails with a decoding error, use a `String` field for it. `BsonConverter.fromBson` and `BsonConverter.asMap` still throw an `ArithmeticException` for these values. A negative zero `Decimal128` is read as a zero `BigDecimal` with the scale of the value; the sign is lost (a `BigDecimal` has no negative zero), so writing it back stores `0`.

## Document fields in typed reads
A field of type `Document` or `List[Document]` in a case class cannot be read by a typed read (e.g. in a `MongoDAO`). The JSON of the stored document is an object, but `DocumentOneCodec` (and `DocumentOneFormat`) decodes a `Document` from a JSON string, so decoding fails. This is not new in 4.0.0 (before, such a field failed the same way). Use a `Map[String, Any]` field (decoded with `MapStringAnyCodec`) or a circe `Json` field instead.

## Implicit AnyCodec
`CirceCodecs` has an implicit `Codec[Any]` (`AnyCodec`). Under Scala 3 it can be chosen instead of the encoder of a field type, e.g. for a `Status.Value` field in a sttp request body. To use only your own encoders, override it with a non implicit value in your schema:

```scala
override lazy val AnyCodec: Codec[Any] = Codec.from(Decoder.decodeJson.map(decodeFromJson), Encoder.instance[Any](encodeAnyToJson(_)))
```
