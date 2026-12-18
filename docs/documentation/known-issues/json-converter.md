# Known Issues - Json Converter

## Scala 2
Under scala 2 the json converter have some issues with the json parser and the Any Class in `toJson` Method and needs an explicit cast to `Any`. Circe does not support this format by default.

For scala 3 you can ignore this issue.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/json/JsonConversionSuite.scala#known-issue-any-format{scala}

## Values without Json format
`encodeAnyToJson` (used by `AnyCodec` and for `Map[String, Any]` and `Document` values) converts

* `Enumeration` values and Scala 3 `enum` values without parameters to their name, e.g. `"ACTIVE"`
* values of other unknown types to their `toString` value

`decodeFromJson` has no type information, so an `Enumeration` value is decoded as `String`.

## Key order
From 4.0.0 `encodeAnyToJson` lists the keys of a case class in declaration order and the keys of a `Map` in the iteration order of the map (a `ListMap` keeps its insertion order, a plain `Map` of more than four entries has no defined order). This applies to `toJson` of `Any` and `Map[String, Any]` values (and case classes inside them), to `AnyCodec`, `MapStringAnyCodec` and to the parameters of `MongoPreparedStatement`. Up to 3.3.7 the keys were listed in hash order. The JSON content is the same, JSON object key order is not semantic, but the text differs, so do not compare JSON strings of these values.

`toJson[A](a)` of a typed case class uses the derived circe encoder and listed the fields in declaration order in 3.3.7 already. `toJson(document)` converts the document through a `mutable.HashMap`, so the key order of a `Document` is still not defined.

## Document in `encodeAnyToJson`
Every `org.mongodb.scala.Document` passed to `encodeAnyToJson` is encoded as `{"underlying": "<toString>"}`, because the `Document` case is unreachable behind the `Product` case (kept as in 3.3.7, not fixed in 4.0). For typed reads this means that a document inside an array inside an array (a field like `List[List[Inner]]`) cannot be decoded and fails with `MongoCampDecodingException`.

## Implicit AnyCodec
`CirceCodecs` has an implicit `Codec[Any]` (`AnyCodec`). Under Scala 3 it can be chosen instead of the encoder of a field type, e.g. for a `Status.Value` field in a sttp request body. To use only your own encoders, override it with a non implicit value in your schema:

```scala
override lazy val AnyCodec: Codec[Any] = Codec.from(Decoder.decodeJson.map(decodeFromJson), Encoder.instance[Any](encodeAnyToJson(_)))
```
