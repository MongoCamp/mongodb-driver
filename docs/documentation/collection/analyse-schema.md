# Analyse Schema
The driver supports an automated detection of the schema of an existing collection. The schema is used to detect the types of the columns. 

## Usage 

### Schema Analysis
Analyse a collection to detect the values for each field and the percentage distribution of the types. 

`percentageOfAnalysed` is the fraction of the collection that was analysed (`sample / count`, for example `0.1` for `sample = Some(100)` on 1 000 documents, about `1.0` for a full analysis, `0.0` for an empty collection). `count` is the estimated document count of the collection (`estimatedDocumentCount`), so the value is clamped to `0.0` to `1.0` and a full analysis is not guaranteed to be exactly `1.0`: with an overestimated count it can be below `1.0`. To tell a sample from a full analysis compare with the `sample` argument you passed, not with `percentageOfAnalysed < 1.0`. Before 4.0 it was computed with an integer division and was `0` whenever fewer documents than the collection holds were analysed.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/schema/SchemaSuite.scala#schema-analysis

### Detect Schema 
The Schema Detector can be used to detect the schema of a collection and is based on [Schema Anaysis](analyse-schema.md#schema-analysis).  The schema is used to detect the types of the columns and generate a [JSON Schema](https://json-schema.org) for the collection. In case of multiple types of a field the Generation of the JSON Schema use the type with the most elements. 

:::tip
The [JSON Schema](https://json-schema.org) format can be use to validate or generate data, as well to secure your [Mongo Collection](https://www.mongodb.com/docs/manual/core/schema-validation/).
:::

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/schema/SchemaSuite.scala#schema-explorer

### BSON types in the JSON Schema
Every BSON type becomes a valid JSON Schema type (`string`, `number`, `integer`, `boolean`, `object`, `array`, `null`). A BSON type that has no JSON equivalent keeps its name in the annotation `x-bsonType`:

| BSON type | JSON Schema |
|---|---|
| `int`, `long` | `integer` |
| `double` | `number` |
| `decimal` | `number`, `x-bsonType: decimal` |
| `string`, `bool`, `null` | `string`, `boolean`, `null` |
| `objectId` | `string` with `pattern`, `x-bsonType: objectId` |
| `date` | `string` with `format: date-time`, `x-bsonType: date` |
| `binData` | `string` with `contentEncoding: base64`, `x-bsonType: binData` |
| `timestamp`, `minKey`, `maxKey` | `object`, `x-bsonType` is the BSON type |
| `regex`, `javascript`, `javascriptWithScope`, `symbol`, `dbPointer` | `string`, `x-bsonType` is the BSON type |
| `undefined` | `null`, `x-bsonType: undefined` |

A field without any detected type is `{}` (any value). A field with several types is an `anyOf` over their schemas (several BSON types share one JSON type, so `oneOf` would reject a value that matches two). Number types that are mixed (integer, double, decimal) are merged to a plain `number`, the `x-bsonType` of a decimal is lost then.

### Schema for a MongoDB validator
The `$jsonSchema` validator of MongoDB supports neither `$ref` nor `$defs`, and it rejects the keywords `$schema`, `format`, `contentEncoding` and `x-bsonType`. `JsonSchema.inlined` returns the schema with every `$ref` replaced by its definition and without `$defs`; it is finite because the definition names are unique per path and the analysis depth is limited. `JsonSchema.toValidatorSchema` converts the inlined schema further for a validator: `x-bsonType` becomes `bsonType`, `integer` becomes `bsonType` `["int", "long"]` and the unsupported keywords are removed.

The example needs `import dev.mongocamp.driver.mongodb._` (`documentFromScalaMap`, `.result()` on observables), `import dev.mongocamp.driver.mongodb.schema.SchemaExplorer` and the classes `CreateCollectionOptions`, `ValidationOptions`, `ValidationLevel` and `ValidationAction` from `org.mongodb.scala.model`. `source` is the `MongoDAO` of the analysed collection, `TestDatabase.provider` stands for your `DatabaseProvider` and `target` is the `MongoDAO` of the new collection (use its collection name).

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/schema/SchemaBsonTypesSuite.scala#schema-validator

`validator` is the `validator` option of `createCollection` (or of `collMod`); the example creates the collection with the validator, strict level and error action.

:::warning
The validator is strict and built from the sampled documents: `additionalProperties` is `false` and `required` lists the fields every sampled document has. Documents with other fields or without a required field are rejected, so analyse a representative (or the full) collection and review the schema before you enable it with `validationAction: error`.
:::
