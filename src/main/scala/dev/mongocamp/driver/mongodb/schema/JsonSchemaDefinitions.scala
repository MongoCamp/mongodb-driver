package dev.mongocamp.driver.mongodb.schema

import scala.collection.mutable

/** The definitions of a schema while it is built, and the names given to them. */
private[schema] class JsonSchemaDefinitions {
  private val definitions = mutable.Map[String, JsonSchemaDefinition]()
  private val nameCounts  = mutable.Map[String, Int]()

  /** A unique name for a further definition: `Level`, `Level_1`, `Level_2`. The base name must not contain an underscore, so numbered names of different base
    * names are never equal.
    */
  def newName(baseName: String): String = {
    val count = nameCounts.getOrElse(baseName, 0)
    nameCounts.put(baseName, count + 1)
    if (count == 0) baseName else s"${baseName}_$count"
  }

  def put(name: String, definition: JsonSchemaDefinition): Unit = definitions.put(name, definition)

  def toMap: Map[String, JsonSchemaDefinition] = definitions.toMap
}
