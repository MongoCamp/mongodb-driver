package dev.mongocamp.driver.mongodb.schema

import dev.mongocamp.driver.mongodb.json._
import dev.mongocamp.driver.mongodb.json.JsonConverter

case class JsonSchema(`$schema`: String, `$ref`: String, `$defs`: Map[String, JsonSchemaDefinition]) {
  @deprecated("use $defs", "4.0.0")
  def definitions: Map[String, JsonSchemaDefinition] = `$defs`

  /** The schema of the root definition with every `$ref` replaced by its definition and without `$defs`. Definition names are unique per path and the analysis
    * depth is limited, so the result is finite. A MongoDB `$jsonSchema` validator does not support `$ref`/`$defs`, for a validator use `toValidatorSchema`.
    */
  def inlined: Map[String, Any] = {
    def resolve(ref: String, seen: Set[String]): Map[String, Any] = {
      val name = ref.stripPrefix("#/$defs/")
      `$defs`.get(name) match {
        case Some(definition) if definition != null && !seen.contains(name) =>
          val base = Map[String, Any](
            "type"                 -> definition.`type`,
            "title"                -> definition.title,
            "additionalProperties" -> definition.additionalProperties,
            "properties"           -> definition.properties.map(
              p => p._1 -> inlineValue(p._2, seen + name)
            )
          )
          // an empty required array is invalid in a MongoDB validator
          if (definition.required.isEmpty) base else base + ("required" -> definition.required)
        case _ => Map[String, Any]()
      }
    }
    def inlineValue(value: Any, seen: Set[String]): Any = value match {
      case map: Map[_, _] =>
        val schema = map.asInstanceOf[Map[String, Any]]
        schema.get("$ref") match {
          case Some(ref: String) => resolve(ref, seen)
          case _                 =>
            schema.map(
              e => e._1 -> inlineValue(e._2, seen)
            )
        }
      case list: List[_] => list.map(inlineValue(_, seen))
      case other         => other
    }
    Map[String, Any]("$schema" -> `$schema`) ++ resolve(`$ref`, Set())
  }

  /** `inlined` converted to the keywords a MongoDB `$jsonSchema` validator accepts: `x-bsonType` becomes `bsonType`, `integer` becomes `bsonType` `int` or
    * `long`, `$schema`, `format` and `contentEncoding` are removed (MongoDB rejects unknown keywords).
    */
  def toValidatorSchema: Map[String, Any] = {
    def node(schema: Map[String, Any]): Map[String, Any] = {
      val withoutUnsupported = schema.filterNot(
        e => Set("$schema", "format", "contentEncoding", "x-bsonType").contains(e._1)
      )
      val typed = (schema.get("x-bsonType"), schema.get("type")) match {
        case (Some(bson: String), _) if JsonSchema.BsonTypeAliases.contains(bson) => withoutUnsupported - "type" + ("bsonType" -> bson)
        case (Some(_), _)                                                         => withoutUnsupported - "type" // unknown alias: any value
        case (None, Some("integer"))                                              => withoutUnsupported - "type" + ("bsonType" -> List("int", "long"))
        case _                                                                    => withoutUnsupported
      }
      typed.map {
        case ("properties", props: Map[_, _]) =>
          "properties" -> props
            .asInstanceOf[Map[String, Map[String, Any]]]
            .map(
              p => p._1 -> node(p._2)
            )
        case ("items", items: Map[_, _]) => "items" -> node(items.asInstanceOf[Map[String, Any]])
        case ("anyOf", list: List[_])    =>
          "anyOf" -> list.map(
            i => node(i.asInstanceOf[Map[String, Any]])
          )
        case other => other
      }
    }
    node(inlined)
  }

  def toJson: String = {
    new JsonConverter().toJson(this)
  }
}

object JsonSchema {
  private[schema] val BsonTypeAliases: Set[String] = Set(
    "double",
    "string",
    "object",
    "array",
    "binData",
    "undefined",
    "objectId",
    "bool",
    "date",
    "null",
    "regex",
    "dbPointer",
    "javascript",
    "symbol",
    "javascriptWithScope",
    "int",
    "timestamp",
    "long",
    "decimal",
    "minKey",
    "maxKey"
  )

  def apply(objectName: String, definitions: Map[String, JsonSchemaDefinition]): JsonSchema = {
    JsonSchema("https://json-schema.org/draft/2020-12/schema", s"#/$$defs/$objectName", definitions)
  }
}
