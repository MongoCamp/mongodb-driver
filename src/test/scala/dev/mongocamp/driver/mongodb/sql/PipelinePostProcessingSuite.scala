package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.jdbc.BaseJdbcSuite
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.mongodb.scala.bson.BsonArray
import org.mongodb.scala.bson.BsonDocument
import org.mongodb.scala.bson.BsonValue
import org.mongodb.scala.Document
import scala.collection.mutable
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._

/** Post processing of a SELECT inside the pipeline (Task 3 of the performance plan): `_id` removal and label renames. Tests named "RED" fail on the code before
  * the change, "characterization" tests pass before and after.
  */
class PipelinePostProcessingSuite extends BaseJdbcSuite {

  private val ProjectNoId: BsonDocument = org.bson.BsonDocument.parse("""{"$project": {"_id": 0}}""")

  private def holder(sql: String): MongoSqlQueryHolder = MongoSqlQueryHolder(sql)

  private def stages(sql: String, excludeUnselectedId: Boolean = false): List[BsonDocument] =
    holder(sql).getAggregatePipeline(excludeUnselectedId).map(_.toBsonDocument)

  private def runRows(sql: String): List[BsonDocument] =
    holder(sql).run(TestDatabase.provider).resultList().map(_.toBsonDocument)

  private def number(doc: BsonDocument, key: String): Long = doc.get(key).asNumber().longValue()

  test("RED: a case variant of the same aggregate keeps only the first label, as the Scala rename did") {
    val keys = runRows("select sum(p.age), SUM(p.age) from people p").head.keySet().asScala.toList
    assert(keys.contains("sum(p.age)"), keys.toString)
    assert(!keys.contains("SUM(p.age)"), keys.toString)
  }

  test("characterization: renamed aggregate labels come last in select order") {
    val keys = runRows("select sum(p.age), p.gender from people p group by p.gender").head.keySet().asScala.toList
    assertEquals(keys, List("_id", "gender", "sum(p.age)"))
  }

  // (1) _id removal ----------------------------------------------------------------------------------------------------------------------

  test("RED: excludeUnselectedId appends {$project: {_id: 0}} last for SELECT name") {
    assertEquals(stages("select name from people", excludeUnselectedId = true).lastOption, Some(ProjectNoId))
  }

  test("RED: the _id stage comes after $limit") {
    val pipeline = stages("select name from people limit 3", excludeUnselectedId = true)
    assertEquals(pipeline.lastOption, Some(ProjectNoId))
    assert(pipeline.dropRight(1).exists(_.containsKey("$limit")), pipeline.toString)
  }

  test("characterization: no _id stage for SELECT _id, name and SELECT * (also with excludeUnselectedId)") {
    List("select _id, name from people", "select * from people").foreach {
      sql =>
        assert(!stages(sql, excludeUnselectedId = true).lastOption.contains(ProjectNoId), sql)
        assert(!stages(sql).lastOption.contains(ProjectNoId), sql)
    }
  }

  test("characterization: no _id stage without the option") {
    assert(!stages("select name from people").lastOption.contains(ProjectNoId))
  }

  test("characterization: the public run keeps _id") {
    val rows = runRows("select name from people")
    assert(rows.nonEmpty)
    assert(rows.forall(_.containsKey("_id")))
  }

  test("RED: run with excludeUnselectedId returns documents without _id") {
    val rows = holder("select name from people").run(TestDatabase.provider, true, 0, Duration.Inf, RunOptions(excludeUnselectedId = true)).resultList()
    assert(rows.nonEmpty)
    assert(rows.forall(!_.toBsonDocument.containsKey("_id")))
    assert(rows.forall(_.toBsonDocument.containsKey("name")))
  }

  test("characterization: run with excludeUnselectedId keeps _id of SELECT _id, name") {
    val rows = holder("select _id, name from people").run(TestDatabase.provider, true, 0, Duration.Inf, RunOptions(excludeUnselectedId = true)).resultList()
    assert(rows.nonEmpty)
    assert(rows.forall(_.toBsonDocument.containsKey("_id")))
  }

  // (2) rename stage ---------------------------------------------------------------------------------------------------------------------

  private val renameSql = List("select sum(p.age) from people p", "select count(p.id), p.city from people p group by p.city")

  test("RED: the pipeline renames the aggregate labels with $replaceRoot and $arrayToObject") {
    renameSql.foreach {
      sql =>
        val replaceRoot = stages(sql).filter(_.containsKey("$replaceRoot"))
        assert(replaceRoot.nonEmpty, sql)
        assert(replaceRoot.exists(_.toJson.contains("$arrayToObject")), sql)
    }
  }

  test("RED: the observable of run is not a MapObservable (no Scala rename after the rows arrive)") {
    renameSql.foreach {
      sql =>
        val observable = holder(sql).run(TestDatabase.provider)
        assertNotEquals(observable.getClass.getSimpleName, "MapObservable", sql)
    }
  }

  test("characterization: the dotted aggregate label and its value are unchanged") {
    val ages = runRows("select age from people").map(number(_, "age"))
    val rows = runRows("select sum(p.age) from people p")
    assertEquals(rows.size, 1)
    assertEquals(number(rows.head, "sum(p.age)"), ages.sum)
    assert(!rows.head.keySet().asScala.exists(_.startsWith("_mongocamp")), rows.head.toString)
  }

  test("characterization: labels and values of a grouped query are unchanged") {
    val genders  = runRows("select gender from people").map(_.getString("gender").getValue)
    val expected = genders.groupBy(identity).map {
      case (gender, list) => gender -> list.size.toLong
    }
    val rows = runRows("select count(p.id), p.gender from people p group by p.gender")
    assertEquals(
      rows
        .map(
          r => r.getString("gender").getValue -> number(r, "count(p.id)")
        )
        .toMap,
      expected
    )
    assert(rows.forall(!_.keySet().asScala.exists(_.startsWith("_mongocamp"))), rows.toString)
  }

  test("characterization: an aggregate over a collection without the field reads 0 and leaks no internal field") {
    val dao = TestDatabase.provider.dao("pipeline-post-processing-guard")
    dao.insertOne(Document("name" -> "x")).result()
    try {
      val rows = runRows("select sum(p.age) from `pipeline-post-processing-guard` p")
      assertEquals(rows.size, 1)
      assertEquals(number(rows.head, "sum(p.age)"), 0L)
      assert(!rows.head.keySet().asScala.exists(_.startsWith("_mongocamp")), rows.head.toString)
      val plain = runRows("select * from `pipeline-post-processing-guard`")
      assertEquals(plain.size, 1)
      assertEquals(plain.head.getString("name").getValue, "x")
    }
    finally dao.drop().result()
  }

  // (3) operator allow-list --------------------------------------------------------------------------------------------------------------

  /** Every `$operator` key (stage, query or expression operator) allowed in a generated pipeline; MongoDB 4.4 is the oldest supported server. */
  private val Mongo44Operators: Set[String] = Set(
    // pipeline stages
    "$match",       // 2.2
    "$project",     // 2.2
    "$group",       // 2.2
    "$sort",        // 2.2
    "$limit",       // 2.2
    "$skip",        // 2.2
    "$unwind",      // 2.2
    "$addFields",   // 3.4
    "$replaceRoot", // 3.4
    "$facet",       // 3.4
    "$count",       // 3.4
    "$lookup",      // 3.2
    "$replaceWith", // 4.2
    "$set",         // 4.2
    "$unset",       // 4.2
    // $group accumulators
    "$sum",        // 2.2
    "$avg",        // 2.2
    "$min",        // 2.2
    "$max",        // 2.2
    "$first",      // 2.2
    "$last",       // 2.2
    "$push",       // 2.2
    "$addToSet",   // 2.2
    "$stdDevPop",  // 3.2
    "$stdDevSamp", // 3.2
    // query operators
    "$eq",        // 2.2
    "$ne",        // 2.2
    "$gt",        // 2.2
    "$gte",       // 2.2
    "$lt",        // 2.2
    "$lte",       // 2.2
    "$in",        // 2.2
    "$nin",       // 2.2
    "$and",       // 2.2
    "$or",        // 2.2
    "$nor",       // 2.2
    "$not",       // 2.2
    "$regex",     // 2.2
    "$options",   // 2.2
    "$exists",    // 2.2
    "$type",      // 2.2
    "$expr",      // 3.6
    "$size",      // 2.2
    "$mod",       // 2.2
    "$elemMatch", // 2.2
    // expression operators
    "$cond",          // 2.2
    "$ifNull",        // 2.2
    "$switch",        // 3.4
    "$literal",       // 2.6
    "$concat",        // 2.4
    "$toUpper",       // 2.2
    "$toLower",       // 2.2
    "$substrCP",      // 3.4
    "$strLenCP",      // 3.4
    "$trim",          // 4.0
    "$add",           // 2.2
    "$subtract",      // 2.2
    "$multiply",      // 2.2
    "$divide",        // 2.2
    "$abs",           // 3.2
    "$ceil",          // 3.2
    "$floor",         // 3.2
    "$sqrt",          // 3.2
    "$pow",           // 3.2
    "$cmp",           // 2.2
    "$arrayToObject", // 3.4.4
    "$objectToArray", // 3.4.4
    "$mergeObjects",  // 3.6
    "$arrayElemAt",   // 3.2
    "$concatArrays",  // 3.2
    "$filter",        // 3.2
    "$map",           // 2.6
    "$reduce",        // 3.4
    "$replaceAll",    // 4.4
    "$isArray",       // 3.2
    "$toString",      // 4.0
    "$toInt",         // 4.0
    "$toLong",        // 4.0
    "$toDouble",      // 4.0
    "$toDecimal",     // 4.0
    "$convert",       // 4.0
    "$dateToString",  // 3.0
    "$let"            // 2.6
  )

  /** Every key starting with `$` anywhere in the given value (documents and arrays are walked recursively). */
  private def operatorKeys(value: BsonValue): Set[String] = {
    val found                    = mutable.Set[String]()
    def walk(v: BsonValue): Unit =
      if (v.isDocument) {
        v.asDocument().entrySet().asScala.foreach {
          entry =>
            if (entry.getKey.startsWith("$")) found += entry.getKey
            walk(entry.getValue)
        }
      }
      else if (v.isArray) {
        val array: BsonArray = v.asArray()
        array.getValues.asScala.foreach(walk)
      }
    walk(v = value)
    found.toSet
  }

  private def unknownOperators(stageList: List[BsonDocument]): Set[String] =
    stageList
      .flatMap(
        stage => operatorKeys(stage)
      )
      .toSet
      .diff(Mongo44Operators)

  private val allowListStatements: List[String] = List(
    "select * from people",
    "select concat('t:', tags) as t from people",
    "select * from people where id = 1",
    "select * from people p where p.id = 1",
    "select * from people where age is not null",
    "select * from people where blubber is null",
    "select * from people where name like 'Massey%'",
    "select * from people where name not like 'Massey%'",
    "select * from people where name like 'a!%b%' escape '!'",
    "select * from people where age < 30 order by id asc",
    "select * from people where age in (30, 18, 25, 22)",
    "select * from people p join t11_orders o on p.id = o.pid where p.id = 1",
    "select * from people p1 join people p2 on p1.id = p2.id where p1.id = 1",
    "select *, name as n from people where id = 1",
    "select name as n, age from people where age > 30",
    "select name as age, * from people where id = 1",
    "select id, guid, name, age, balance from people where age not in (30, 18, 25, 22) order by id asc",
    "select name from people where registered = TIMESTAMP '2014-04-19 22:44:27'",
    "select age, guid as internal from people where balance BETWEEN 1500 AND 2000",
    "select age, guid as internal from people where balance not BETWEEN 1500 AND 2000",
    "select name as n from people order by n",
    "select distinct age from people",
    "select distinct p.age as a from people p order by a desc",
    "select distinct age, count(*) as c from people group by age, gender order by age, c",
    "select distinct favoriteFruit, count(*) from people order by count(*) desc",
    "select count(*) as cnt from people",
    "select count(*) as cnt from people having count(*) > 1",
    "select count(*) as tmp, sum(age) from people;",
    "select max(p.age) as m from people p",
    "select sum(p.age) from people p",
    "select count(p.id), p.city from people p group by p.city",
    "select age, count(*) as cnt from people group by age having cnt > 10 order by age",
    "select age, count(*) as cnt, sum(age) as s from people p group by p.age order by age",
    "select age, count(*) as tmp, sum(age) from people group by age having count(*) > 10 order by age limit 5 offset 5;",
    "select age, avg(age) from people group by age",
    "select age, sum(age) from people group by age order by SUM(age) desc",
    "select age, gender, count(*) as c from people group by age, gender",
    "select gender from people group by gender having count(distinct age) > 1",
    "select count(distinct p.id) as c from people p",
    "select id, age from people order by age desc, id, name, email, balance",
    "select p.age, count(*) as cnt, sum(p.age) as s from people p group by p.age order by p.age"
  )

  test("characterization: the statements of the allow-list test are enough and all build a pipeline") {
    assert(allowListStatements.size >= 40, allowListStatements.size.toString)
  }

  test("characterization: every operator of the generated pipelines is a MongoDB 4.4 operator") {
    allowListStatements.foreach {
      sql =>
        List(false, true).foreach {
          exclude =>
            val unknown = unknownOperators(stages(sql, excludeUnselectedId = exclude))
            assert(unknown.isEmpty, s"$sql (excludeUnselectedId = $exclude) uses operators outside the 4.4 set: $unknown")
        }
    }
  }

  test("characterization: the walker flags $setField (MongoDB 5.0) nested in arrays and documents") {
    val stage = org.bson.BsonDocument.parse(
      """{"$replaceRoot": {"newRoot": {"$arrayToObject": [[{"k": "a", "v": {"$setField": {"field": "x", "input": "$$ROOT", "value": 1}}}]]}}}"""
    )
    assertEquals(unknownOperators(List(stage)), Set("$setField"))
    assertEquals(unknownOperators(List(org.bson.BsonDocument.parse("""{"$match": {"$or": [{"a": {"$gt": 1}}]}}"""))), Set.empty[String])
  }

  // (4) SHOW TABLES through JDBC ---------------------------------------------------------------------------------------------------------

  test("characterization: SHOW TABLES through executeQuery keeps labels and rows (the _id stage must not touch other commands)") {
    val holderRows = holder("show tables").run(TestDatabase.provider).resultList().map(_.toBsonDocument)
    assert(holderRows.nonEmpty)
    val expectedLabels = holderRows.head.keySet().asScala.toSet - "_id"
    val expectedNames  = holderRows.map(_.getString("name").getValue).toSet

    val resultSet = connection.createStatement().executeQuery("show tables")
    val metaData  = resultSet.getMetaData
    val labels    = (1 to metaData.getColumnCount).map(metaData.getColumnLabel).toSet
    val names     = mutable.Set[String]()
    while (resultSet.next()) names += resultSet.getString("name")

    assertEquals(labels, expectedLabels)
    assert(labels.contains("name"), labels.toString)
    assert(names.contains("people"), names.toString)
    assertEquals(names.toSet, expectedNames)
  }

  // (5) alias and join: the base table is filtered before the alias and $lookup stages (Task 21) -----------------------------------------

  private def withTask21Data[T](body: => T): T = {
    val peopleDao = TestDatabase.provider.dao("t21_people")
    val ordersDao = TestDatabase.provider.dao("t21_orders")
    peopleDao.drop().result()
    ordersDao.drop().result()
    peopleDao
      .insertMany(
        List(
          Document("_id" -> 1, "name" -> "Ann", "age" -> 35),
          Document("_id" -> 2, "name" -> "Bob", "age" -> 25),
          Document("_id" -> 3, "name" -> "Cid", "age" -> 40)
        )
      )
      .result()
    ordersDao
      .insertMany(
        List(
          Document("_id" -> 10, "pid" -> 1, "x" -> 1),
          Document("_id" -> 11, "pid" -> 1, "x" -> 2),
          Document("_id" -> 12, "pid" -> 3, "x" -> 2),
          Document("_id" -> 13, "pid" -> 2, "x" -> 1)
        )
      )
      .result()
    try body
    finally {
      peopleDao.drop().result()
      ordersDao.drop().result()
    }
  }

  private def parsed(json: String*): List[BsonDocument] = json.toList.map(org.bson.BsonDocument.parse(_))

  // the $match of a stage as its only condition: field -> operator document
  private def matchedFields(stage: BsonDocument): Set[String] =
    if (stage.containsKey("$match")) stage.get("$match").asDocument().keySet().asScala.toSet else Set.empty

  private def assertAgeGreater30(stage: BsonDocument, context: String): Unit = {
    assertEquals(matchedFields(stage), Set("age"), context)
    assertEquals(stage.get("$match").asDocument().get("age").asDocument().get("$gt").asNumber().longValue(), 30L, context)
  }

  test("characterization: select * of a single table alias keeps labels and values") {
    withTask21Data {
      assertEquals(
        runRows("select * from t21_people p where p.age > 30"),
        parsed("""{"_id": 1, "name": "Ann", "age": 35}""", """{"_id": 3, "name": "Cid", "age": 40}""")
      )
    }
  }

  test("characterization: select p.name of a single table alias keeps labels and values") {
    withTask21Data {
      assertEquals(
        runRows("select p.name from t21_people p where p.age > 30 order by p.name"),
        parsed("""{"name": "Ann", "p": {"name": "Ann"}}""", """{"name": "Cid", "p": {"name": "Cid"}}""")
      )
    }
  }

  test("characterization: join with a base filter and a joined filter keeps labels and values") {
    withTask21Data {
      assertEquals(
        runRows("select p.name, o.x from t21_people p join t21_orders o on p._id = o.pid where p.age > 30 and o.x = 1"),
        parsed("""{"name": "Ann", "x": 1, "p": {"name": "Ann"}, "o": {"x": 1}}""")
      )
    }
  }

  test("single table alias has no $$ROOT stage") {
    List("select * from t21_people p where p.age > 30", "select p.name from t21_people p where p.age > 30 order by p.name").foreach {
      sql =>
        val pipeline = stages(sql)
        assert(!pipeline.exists(_.toJson.contains("$$ROOT")), s"$sql: $pipeline")
        assertAgeGreater30(pipeline.head, sql)
    }
  }

  test("join pushes base filter first") {
    withTask21Data {
      val sql      = "select p.name, o.x from t21_people p join t21_orders o on p._id = o.pid where p.age > 30 and o.x = 1"
      val pipeline = stages(sql)
      assertAgeGreater30(pipeline.head, pipeline.toString)
      val lookupIndex = pipeline.indexWhere(_.containsKey("$lookup"))
      assert(lookupIndex > 0, pipeline.toString)
      assert(
        pipeline
          .drop(lookupIndex + 1)
          .exists(
            stage => matchedFields(stage) == Set("o.x")
          ),
        pipeline.toString
      )
      assertEquals(runRows(sql), parsed("""{"name": "Ann", "x": 1, "p": {"name": "Ann"}, "o": {"x": 1}}"""))
    }
  }

  // characterization of the alias and join output before the alias stage was removed (Task 21 fix round) ---------------------------------

  private def withTask21Docs[T](body: => T): T = {
    val dao = TestDatabase.provider.dao("t21_docs")
    dao.drop().result()
    dao
      .insertMany(
        List(
          Document(
            "_id"     -> 1,
            "name"    -> "Ann",
            "age"     -> 35,
            "address" -> Document("city" -> "X", "zip" -> "1"),
            "items"   -> List(Document("name" -> "a"), Document("name" -> "b"))
          ),
          Document("_id" -> 2, "name" -> "Bob", "age" -> 25),
          Document("_id" -> 3, "name" -> "Cid", "age" -> 40, "address" -> List(Document("city" -> "Y"), Document("city" -> "Z")))
        )
      )
      .result()
    try body
    finally dao.drop().result()
  }

  test("characterization: unqualified path of an array of documents with an alias") {
    withTask21Docs {
      assertEquals(runRows("select items.name from t21_docs o where o._id < 3"), parsed("""{"items": {"name": ["a", "b"]}}""", """{"items": {}}"""))
    }
  }

  test("characterization: qualified nested path with an alias, missing and array address") {
    withTask21Docs {
      assertEquals(
        runRows("select p.address.city from t21_docs p"),
        parsed(
          """{"address": {"city": "X"}, "p": {"address": {"city": "X"}}}""",
          """{"p": {}}""",
          """{"address": [{"city": "Y"}, {"city": "Z"}], "p": {"address": [{"city": "Y"}, {"city": "Z"}]}}"""
        )
      )
    }
  }

  test("characterization: qualified and unqualified nested path of the same parent with an alias") {
    withTask21Docs {
      assertEquals(
        runRows("select p.address.zip, address.city from t21_docs p where p._id < 3"),
        parsed("""{"address": {"city": "X"}, "p": {"address": {"zip": "1"}}}""", """{"p": {}, "address": {}}""")
      )
    }
  }

  test("guard: a column named like the alias is the column or an error, never the alias document") {
    withTask21Data {
      scala.util.Try(runRows("select p.name, p.age as p from t21_people p order by p.name")) match {
        case scala.util.Success(rows) =>
          assertEquals(rows.map(_.get("p").asNumber().longValue()), List(35L, 25L, 40L))
        case scala.util.Failure(_) => ()
      }
    }
  }

  test("characterization: join with OR across tables") {
    withTask21Data {
      assertEquals(
        runRows("select p.name, o.x from t21_people p join t21_orders o on p._id = o.pid where p.age > 30 or o.x = 2"),
        parsed(
          """{"name": "Ann", "x": 1, "p": {"name": "Ann"}, "o": {"x": 1}}""",
          """{"name": "Ann", "x": 2, "p": {"name": "Ann"}, "o": {"x": 2}}""",
          """{"name": "Cid", "x": 2, "p": {"name": "Cid"}, "o": {"x": 2}}"""
        )
      )
    }
  }

  test("characterization: self join with two aliases") {
    withTask21Data {
      assertEquals(
        runRows("select p1.name, p2.name as other from t21_people p1 join t21_people p2 on p1._id = p2._id where p1.age > 30"),
        parsed("""{"name": "Ann", "other": "Ann", "p1": {"name": "Ann"}}""", """{"name": "Cid", "other": "Cid", "p1": {"name": "Cid"}}""")
      )
    }
  }

  test("characterization: p.* with an alias") {
    withTask21Data {
      assertEquals(
        runRows("select p.* from t21_people p where p.age > 30"),
        parsed("""{"_id": 1, "name": "Ann", "age": 35}""", """{"_id": 3, "name": "Cid", "age": 40}""")
      )
    }
  }

  test("characterization: * next to an aliased column with an alias") {
    withTask21Data {
      assertEquals(runRows("select *, p.age as a from t21_people p where p._id = 1"), parsed("""{"_id": 1, "name": "Ann", "age": 35, "a": 35}"""))
    }
  }

  test("characterization: GROUP BY with an alias") {
    withTask21Data {
      assertEquals(
        runRows("select p.name, count(*) as c from t21_people p where p.age > 30 group by p.name order by p.name"),
        parsed("""{"_id": {"name": "Ann"}, "c": 1, "name": "Ann"}""", """{"_id": {"name": "Cid"}, "c": 1, "name": "Cid"}""")
      )
    }
  }

  test("characterization: selected p._id with an alias") {
    withTask21Data {
      assertEquals(
        runRows("select p._id, p.name from t21_people p where p.age > 30"),
        parsed("""{"_id": 1, "name": "Ann", "p": {"_id": 1, "name": "Ann"}}""", """{"_id": 3, "name": "Cid", "p": {"_id": 3, "name": "Cid"}}""")
      )
    }
  }

  test("characterization: unaliased base table in a join") {
    withTask21Data {
      assertEquals(
        runRows("select t21_people.name, o.x from t21_people join t21_orders o on t21_people._id = o.pid where t21_people.age > 30 and o.x = 1"),
        parsed("""{"name": "Ann", "x": 1, "t21_people": {"name": "Ann"}, "o": {"x": 1}}""")
      )
    }
  }

  test("characterization: comma join") {
    withTask21Data {
      assertEquals(
        runRows("select p.name, o.x from t21_people p, t21_orders o where p._id = o.pid and p.age > 30 and o.x = 1"),
        parsed("""{"name": "Ann", "x": 1, "p": {"name": "Ann"}, "o": {"x": 1}}""")
      )
    }
  }
}
