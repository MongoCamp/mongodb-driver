package dev.mongocamp.driver.mongodb.schema

import dev.mongocamp.driver.mongodb._
import org.bson.conversions.Bson
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.Document
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.DurationInt

class SchemaExplorer {
  private val NameSeparator: String = "."
  private val FieldSplitter: String = "_/_"
  private val ArrayItemMark: String = "[]"
  private val KeyFieldType          = "$$t"
  private val ObjectName            = "xl"
  private val ArrayName             = "xa"
  private val ArrayElementText      = "[array element]"

  private case class PipelineStage(stage: String, value: Any)

  private def schemaAggregation(deepth: Int, sampleSize: Option[Int]): List[PipelineStage] = {
    val buffer = ArrayBuffer[PipelineStage]()
    buffer ++= sampleSize.map(
      size => PipelineStage("sample", Map("size" -> size))
    )

    buffer += PipelineStage("project", Map("_" -> processObject(deepth, 0, "$$ROOT", List()), "_id" -> 0))

    (0 to deepth).foreach(
      _ => {
        buffer += PipelineStage("unwind", Map("path" -> "$_", "preserveNullAndEmptyArrays" -> true))
        buffer += PipelineStage("replaceRoot", Map("newRoot" -> Map("$cond" -> List(Map("$eq" -> List("$_", null)), "$$ROOT", "$_"))))
      }
    )

    buffer ++=
      List(
        PipelineStage("project", Map("_" -> 0)),
        PipelineStage("project", Map("l" -> "$$REMOVE", "n" -> 1, "t" -> 1, "v" -> "$$REMOVE")),
        PipelineStage("group", Map("_id" -> Map("n" -> "$n", "t" -> "$t"), "c" -> Map("$sum" -> 1))),
        PipelineStage("facet", Map("bS" -> List(Map("$project" -> Map("_id" -> Map("n" -> "$_id.n", "sT" -> "bS", "t" -> "$_id.t"), "c" -> 1))))),
        PipelineStage("project", Map("data" -> Map("$concatArrays" -> List("$bS")))),
        PipelineStage("unwind", "$data"),
        PipelineStage("replaceRoot", Map("newRoot" -> "$data")),
        PipelineStage("group", Map("_id" -> Map("n" -> "$_id.n", "t" -> "$_id.t"), "S" -> Map("$push" -> Map("c" -> "$c", "n" -> "$_id.n", "t" -> "$_id.t")))),
        PipelineStage("replaceRoot", Map("newRoot" -> Map("$mergeObjects" -> "$S"))),
        PipelineStage("sort", Map("t" -> 1)),
        PipelineStage("group", Map("T" -> Map("$push" -> "$$ROOT"), "_id" -> Map("n" -> "$n"), "c" -> Map("$sum" -> "$c"))),
        PipelineStage("project", Map("T" -> 1, "_id" -> 0, "c" -> 1, "n" -> "$_id.n")),
        PipelineStage("sort", Map("n" -> 1))
      )
    buffer.toList
  }

  private case class AggregationField(name: String, value: String, level: Int)

  private def createBranch(`case`: Bson, `then`: Bson): Bson = Map("case" -> `case`, "then" -> `then`)

  private def createLet(in: Bson, vars: Bson): Bson = Map("$let" -> Map("in" -> in, "vars" -> vars))

  private def fieldValue(fieldName: String, fieldLevel: Int) = {
    Map("_" -> null, "e" -> fieldLevel, "n" -> generateFieldName(fieldName), "t" -> KeyFieldType)
  }

  private def generateFieldName(fieldName: String): Any = {
    val field = fieldName
      .replace("$$", "")
      .replace(ObjectName, FieldSplitter ++ ObjectName)
      .replace(ArrayName, FieldSplitter + ArrayName)
      .replace(ArrayItemMark, FieldSplitter + ArrayItemMark)
    val fields = field
      .split(FieldSplitter)
      .filterNot(
        s => s == null || s.isEmpty || s.isBlank
      )
    val responseArray: ArrayBuffer[String] = ArrayBuffer()
    fields.toList
      .map(
        string => string.replace(ObjectName, "$$" ++ ObjectName)
      )
      .foreach(
        string => {
          var fieldName = string
          if (fieldName.startsWith(NameSeparator)) {
            responseArray += NameSeparator
            fieldName = fieldName.substring(1)
          }
          val hasEndingSeperator: Boolean = if (fieldName.endsWith(NameSeparator)) {
            fieldName = fieldName.substring(0, fieldName.length - 1)
            true
          }
          else {
            false
          }
          responseArray += fieldName
          if (hasEndingSeperator) {
            responseArray += NameSeparator
          }
        }
      )

    if (responseArray.size == 1) {
      var result = responseArray.head
      if (!result.startsWith("$$")) {
        result = "$$%s".format(result)
      }
      result
    }
    else {
      Map("$concat" -> responseArray.toList)
    }
  }

  private def processField(maxLevel: Int, field: AggregationField, parents: List[String]): Bson = {
    val newParents       = addToParents(parents, field.name)
    val fullName: String = if (parents.isEmpty) field.name else newParents.mkString
    val stringBranch     = createBranch(Map("$eq" -> List(KeyFieldType, "string")), fieldValue(fullName, field.level))
    val arrayBranch      = createBranch(Map("$eq" -> List(KeyFieldType, "array")), processArrayField(maxLevel, fullName, field, parents))
    val objectBranch     = createBranch(Map("$eq" -> List(KeyFieldType, "object")), processObjectField(maxLevel, fullName, field, parents))
    Map("$switch" -> Map("branches" -> List(stringBranch, arrayBranch, objectBranch), "default" -> fieldValue(fullName, field.level)))
  }

  private def processArrayField(maxLevel: Int, fullName: String, field: AggregationField, parents: List[String]): Bson = {
    val nestedObject = if (field.level >= maxLevel) {
      null
    }
    else {
      Map("$concatArrays" -> List(List(null), processArray(maxLevel, field, parents)))
    }
    Map("_" -> nestedObject, "n" -> generateFieldName(fullName), "t" -> KeyFieldType, "e" -> field.level)
  }

  private def processArray(maxLevel: Int, field: AggregationField, parents: List[String]): Bson = {
    val level   = field.level
    val itemVar = s"$ArrayName$level"
    val item    = AggregationField(ArrayItemMark, itemVar, level + 1)
    Map(
      "$map" -> Map(
        "as"    -> itemVar,
        "in"    -> createLet(processField(maxLevel, item, addToParents(parents, field.name)), createTypeField(item)),
        "input" -> generateFieldName(field.value)
      )
    )
  }

  private def addToParents(list: List[String], newElement: String): List[String] = {
    if (!list.contains(newElement) || newElement.equalsIgnoreCase(ArrayItemMark)) {
      if (list.isEmpty) {
        List(newElement)
      }
      else {
        list ++ List(NameSeparator, newElement)
      }
    }
    else {
      list
    }
  }

  private def processObjectField(maxLevel: Int, fullName: String, field: AggregationField, parents: List[String]): Bson = {
    val nestedObject = if (field.level >= maxLevel) {
      null
    }
    else {
      Map("$concatArrays" -> List(List(null), processObject(maxLevel, field.level + 1, field.value, addToParents(parents, field.name))))
    }
    Map("_" -> nestedObject, "n" -> generateFieldName(fullName), "t" -> KeyFieldType, "e" -> field.level)
  }

  private def processObject(maxLevel: Int, level: Int, objectName: String, parents: List[String]): Bson = {
    val itemVar            = s"$ObjectName$level"
    val field              = AggregationField(s"$itemVar.k", s"$itemVar.v", level)
    val objectNameFunction = if (objectName.startsWith("$$")) objectName else "$$" + objectName
    Map(
      "$map" -> Map(
        "as"    -> itemVar,
        "in"    -> createLet(processField(maxLevel, field, parents), createTypeField(field)),
        "input" -> Map("$objectToArray" -> objectNameFunction)
      )
    )
  }

  private def createTypeField(field: AggregationField): Map[String, Any] = {
    val fieldValue = if (field.value.startsWith("$$")) field.value else "$$" + field.value
    Map("t" -> Map("$type" -> fieldValue))
  }

  private val emptyField = SchemaAnalysisField("ROOT", "", List(), -1, -1, ArrayBuffer())

  private def fieldsToJsonSchemaDefinition(map: mutable.Map[String, JsonSchemaDefinition], objectName: String, fields: List[SchemaAnalysisField]): Unit = {
    map.put(objectName, null)
    val requiredFields = ArrayBuffer[String]()
    val properties     = mutable.Map[String, Map[String, Any]]()
    fields.distinct.foreach(
      field => {
        val fieldMap        = mutable.Map[String, Any]()
        val fieldObjectName = getObjectName(camelCaseObjectName(field.name), map)
        if (field.percentageOfParent == 1.0) {
          requiredFields += field.name
        }
        // reserve the name: the definitions of the sub fields must not take it before the object definition is written
        map.put(fieldObjectName, null)
        schemaOf(field, fieldObjectName, map).foreach(
          element => fieldMap.put(element._1, element._2)
        )
        if (map.get(fieldObjectName).exists(_ == null)) {
          map.remove(fieldObjectName)
        }
        properties.put(field.name, fieldMap.toMap)
      }
    )
    val jsonSchemaDefinition = JsonSchemaDefinition("object", objectName, additionalProperties = false, requiredFields.toList, properties.toMap)
    map.put(objectName, jsonSchemaDefinition)
  }

  private[schema] case class JsonSchemaFieldType(
      name: Option[String],
      pattern: Option[String] = None,
      format: Option[String] = None,
      contentEncoding: Option[String] = None,
      bsonType: Option[String] = None
  )

  /** Every BSON type gets a valid JSON schema type. A BSON type without a JSON equivalent keeps its name in `x-bsonType`. A type that is unknown has no `type` (any value). */
  private[schema] def convertFieldType(fieldType: String): JsonSchemaFieldType = {
    fieldType.toLowerCase(java.util.Locale.ROOT) match {
      case "objectid"                                        => JsonSchemaFieldType(Some("string"), Some("^[a-fA-F0-9]{24}$"), bsonType = Some("objectId"))
      case "bool"                                            => JsonSchemaFieldType(Some("boolean"))
      case "date"                                            => JsonSchemaFieldType(Some("string"), None, Some("date-time"), bsonType = Some("date"))
      case "int" | "long"                                    => JsonSchemaFieldType(Some("integer"))
      case "double" | "float"                                => JsonSchemaFieldType(Some("number"))
      case "decimal"                                         => JsonSchemaFieldType(Some("number"), bsonType = Some("decimal"))
      case "bindata"                                         => JsonSchemaFieldType(Some("string"), contentEncoding = Some("base64"), bsonType = Some("binData"))
      case "timestamp"                                       => JsonSchemaFieldType(Some("object"), bsonType = Some("timestamp"))
      case "minkey"                                          => JsonSchemaFieldType(Some("object"), bsonType = Some("minKey"))
      case "maxkey"                                          => JsonSchemaFieldType(Some("object"), bsonType = Some("maxKey"))
      case "regex"                                           => JsonSchemaFieldType(Some("string"), bsonType = Some("regex"))
      case "javascript"                                      => JsonSchemaFieldType(Some("string"), bsonType = Some("javascript"))
      case "javascriptwithscope"                             => JsonSchemaFieldType(Some("string"), bsonType = Some("javascriptWithScope"))
      case "symbol"                                          => JsonSchemaFieldType(Some("string"), bsonType = Some("symbol"))
      case "dbpointer"                                       => JsonSchemaFieldType(Some("string"), bsonType = Some("dbPointer"))
      case "undefined"                                       => JsonSchemaFieldType(Some("null"), bsonType = Some("undefined"))
      case "string"                                          => JsonSchemaFieldType(Some("string"))
      case "null"                                            => JsonSchemaFieldType(Some("null"))
      case _                                                 => JsonSchemaFieldType(None, bsonType = Some(fieldType))
    }
  }

  private[schema] def scalarSchema(fieldType: String): Map[String, Any] = {
    val convertedFieldType = convertFieldType(fieldType)
    val mutableMap         = mutable.Map[String, Any]()
    convertedFieldType.name.foreach(value => mutableMap.put("type", value))
    convertedFieldType.pattern.foreach(value => mutableMap.put("pattern", value))
    convertedFieldType.format.foreach(value => mutableMap.put("format", value))
    convertedFieldType.contentEncoding.foreach(value => mutableMap.put("contentEncoding", value))
    convertedFieldType.bsonType.foreach(value => mutableMap.put("x-bsonType", value))
    mutableMap.toMap
  }

  /** The element field of an array field: the sub field that stands for the array elements. */
  private def elementFieldOf(field: SchemaAnalysisField): Option[SchemaAnalysisField] = field.subFields.find(_.name.equalsIgnoreCase(ArrayElementText))

  /** The JSON schema of one type of a field. Objects are added to the definitions, arrays describe their elements with `itemsSchema`. */
  private def typeSchema(fieldType: String, field: SchemaAnalysisField, fieldObjectName: String, map: mutable.Map[String, JsonSchemaDefinition]): Map[String, Any] = {
    if (fieldType.equalsIgnoreCase("array")) {
      // a field that is an object and an array of objects needs two definitions
      val elementObjectName =
        if (field.fieldTypes.exists(_.fieldType.equalsIgnoreCase("object"))) getObjectName(s"${fieldObjectName}Item", map) else fieldObjectName
      val items = itemsSchema(elementFieldOf(field), elementObjectName, map)
      items.map(i => Map[String, Any]("type" -> "array", "items" -> i)).getOrElse(Map[String, Any]("type" -> "array"))
    }
    else if (fieldType.equalsIgnoreCase("object")) {
      fieldsToJsonSchemaDefinition(map, fieldObjectName, field.subFields.filterNot(_.name.equalsIgnoreCase(ArrayElementText)).toList)
      Map("$ref" -> s"#/$$defs/$fieldObjectName")
    }
    else {
      scalarSchema(fieldType)
    }
  }

  private def typeSchemas(field: SchemaAnalysisField, fieldObjectName: String, map: mutable.Map[String, JsonSchemaDefinition]): List[Map[String, Any]] = {
    val schemas  = field.fieldTypes.map(t => typeSchema(t.fieldType, field, fieldObjectName, map)).distinct
    val numbers  = schemas.filter(_.get("type").contains("number"))
    val integers = schemas.filter(_.get("type").contains("integer"))
    // an integer is a number and every number schema accepts the others: they are merged to one plain number (the x-bsonType of a decimal is lost)
    if (numbers.nonEmpty && (numbers.size > 1 || integers.nonEmpty)) {
      val plainNumber = Map[String, Any]("type" -> "number")
      val index       = schemas.indexWhere(s => numbers.contains(s) || integers.contains(s))
      val others      = schemas.filterNot(s => numbers.contains(s) || integers.contains(s))
      others.patch(math.min(index, others.size), List(plainNumber), 0)
    }
    else schemas
  }

  /** The schema of a field or array element: the schema of its only type, otherwise `anyOf` over all its types (several BSON types share one JSON type, `oneOf` would reject a value that matches two). A field without a detected type accepts any value (`{}`). */
  private[schema] def schemaOf(field: SchemaAnalysisField, fieldObjectName: String, map: mutable.Map[String, JsonSchemaDefinition]): Map[String, Any] = {
    val schemas = typeSchemas(field, fieldObjectName, map)
    if (schemas.isEmpty) Map[String, Any]()
    else if (schemas.size == 1) schemas.head
    else Map[String, Any]("anyOf" -> schemas)
  }

  /** The `items` schema of an array: the schema of the element type, or `anyOf` over all element types. None if no element was analysed. */
  private def itemsSchema(elementField: Option[SchemaAnalysisField], objectName: String, map: mutable.Map[String, JsonSchemaDefinition]): Option[Map[String, Any]] = {
    elementField.flatMap(
      element =>
        if (element.fieldTypes.isEmpty) None
        else Some(schemaOf(element, objectName, map))
    )
  }

  private def getObjectName(objectName: String, map: mutable.Map[String, JsonSchemaDefinition]): String = {
    val name = if (map.exists(_._1.equals(objectName))) {
      val nameCounterString = objectName.split("_").last
      val count =
        try nameCounterString.toLong
        catch {
          case nF: NumberFormatException => 0
        }
      val nameCounter: Long = if (count.toString.equalsIgnoreCase(nameCounterString)) {
        count + 1
      }
      else {
        1
      }
      getObjectName(s"${objectName}_$nameCounter", map)
    }
    else {
      objectName
    }
    name
  }

  private def camelCaseObjectName(objectName: String) = {
    objectName.split("[^a-zA-Z]").map(_.capitalize).mkString.trim
  }

  private def convertToBsonPipeline(pipeline: List[PipelineStage]): Seq[Bson] = {
    val response: Seq[Bson] = pipeline.map(
      element => {
        val stage      = if (element.stage.startsWith("$")) element.stage else "$" + element.stage
        val bson: Bson = Map(stage -> element.value)
        bson
      }
    )
    response
  }

  /** The aggregation pipeline the field analysis sends to the server (test seam, also reported to `SchemaExplorer.pipelineListener`). */
  private[mongodb] def fieldsPipeline(deepth: Int, sample: Option[Int]): Seq[Bson] = convertToBsonPipeline(schemaAggregation(deepth, sample))

  /** Sampled document count and top level fields. Runs no count query, the ratio of analysed documents is computed by `analyzeSchema`. */
  private[mongodb] def analyzeFields(dao: MongoDAO[Document], deepth: Int = 10, sample: Option[Int] = None): (Long, ArrayBuffer[SchemaAnalysisField]) = {
    val pipeline = fieldsPipeline(deepth, sample)
    SchemaExplorer.pipelineListener(pipeline)
    val dbResponse = dao.findAggregated(pipeline, allowDiskUse = true).resultList(3.minutes.toSeconds.toInt)
    val sampledDataCountOption: Option[Long] = dbResponse
      .find(
        document => document.getString("n").equalsIgnoreCase("_id")
      )
      .map(_.getLongValue("c"))
    // without an _id (e.g. a view that projects it away) the documents are counted separately
    val sampledDataCount = sampledDataCountOption.getOrElse {
      val total = dao.count().result()
      sample.fold(total)(size => math.min(size.toLong, total))
    }
    val fieldsMap        = mutable.Map[String, SchemaAnalysisField]()
    fieldsMap.put(emptyField.name, emptyField.copy(count = sampledDataCount, subFields = ArrayBuffer()))
    dbResponse.foreach(
      document => {
        val documentMap        = mapFromDocument(document)
        val fullName           = documentMap.get("n").map(_.toString).getOrElse("")
        var name: String       = fullName
        var parentName: String = emptyField.name
        var percentage: Double = 0
        val fieldCount         = document.getLongValue("c")

        if (fullName.contains(NameSeparator)) {
          val fieldNames = fullName.split(NameSeparator.charAt(0))
          name = fieldNames.last
          val parentFields = fieldNames.splitAt(fieldNames.length - 1)
          parentName = parentFields._1.mkString(".")
        }
        else {
          percentage = if (sampledDataCount > 0) fieldCount / sampledDataCount.toDouble else 0.0
        }

        val parent = fieldsMap.getOrElse(
          parentName, {
            val newF = emptyField.copy(name = parentName, subFields = ArrayBuffer())
            fieldsMap.put(parentName, newF)
            newF
          }
        )

        if (fullName.contains(NameSeparator)) {
          percentage = if (parent.count > 0) fieldCount.toDouble / parent.count.toDouble else 0.0
        }
        val types: List[SchemaAnalysisFieldType] = documentMap
          .get("T")
          .map(_.asInstanceOf[List[Map[String, Any]]])
          .getOrElse(List())
          .map(
            typeDocument => {
              val doc                         = documentFromScalaMap(typeDocument)
              val count                       = doc.getLongValue("c")
              val fieldTypePercentage: Double = if (parent.count > 0) count.toDouble / parent.count.toDouble else 0.0
              SchemaAnalysisFieldType(doc.getStringValue("t"), count, fieldTypePercentage)
            }
          )

        val newField = SchemaAnalysisField(name.replace(ArrayItemMark, ArrayElementText), fullName, types, fieldCount, percentage, ArrayBuffer())

        parent.subFields.+=(newField)
        fieldsMap.put(s"$parentName$NameSeparator$name".replace("ROOT.", ""), newField)
      }
    )

    (sampledDataCount, fieldsMap.get("ROOT").map(_.subFields).getOrElse(ArrayBuffer()))
  }

  def analyzeSchema(dao: MongoDAO[Document], deepth: Int = 10, sample: Option[Int] = None): SchemaAnalysis = {
    val (sampledDataCount, fields) = analyzeFields(dao, deepth, sample)
    // the count is estimated and can be below the sample: the count is never smaller than the sample
    val countResponse = math.max(dao.collection.estimatedDocumentCount().result(), sampledDataCount)
    val fieldPercentage: Double = if (countResponse <= 0) 0 else sampledDataCount.toDouble / countResponse.toDouble
    SchemaAnalysis(countResponse, sampledDataCount, fieldPercentage, fields)
  }

  def detectSchema(dao: MongoDAO[Document], deepth: Int = 10, sample: Option[Int] = None): JsonSchema = {
    val objectName = camelCaseObjectName(dao.collection.namespace.getCollectionName)
    val analysis   = analyzeSchema(dao, deepth, sample)
    val map        = mutable.Map[String, JsonSchemaDefinition]()
    fieldsToJsonSchemaDefinition(map, objectName, analysis.fields.toList)
    JsonSchema(objectName, map.toMap)
  }

}

object SchemaExplorer {

  /** Called with every field analysis pipeline before it is sent (test seam). */
  @volatile private[mongodb] var pipelineListener: Seq[Bson] => Unit = _ => ()
}
