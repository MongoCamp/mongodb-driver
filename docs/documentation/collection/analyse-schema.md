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