package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.mongodb.GenericObservable
import java.util.TimeZone
import org.mongodb.scala.bson.BsonDocument
import org.mongodb.scala.documentToUntypedDocument
import scala.jdk.CollectionConverters._

class SelectSqlSuite extends BasePersonSuite {

  private def likeCount(sql: String): Int = MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().size

  test("WHERE with a constant comparison of two literals") {
    // 1=0 is the schema probe of JDBC tools: no rows
    assertEquals(likeCount("SELECT * FROM people WHERE 1 = 0"), 0)
    val all = likeCount("SELECT * FROM people")
    assertEquals(likeCount("SELECT * FROM people WHERE 1 = 1"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE NOT (1 = 0)"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE 'a' <> 'a'"), 0)
    assertEquals(likeCount("SELECT * FROM people WHERE 2 > 1.5"), all)
    // a number and a string are different types and never equal
    assertEquals(likeCount("SELECT * FROM people WHERE 1 = '1'"), 0)
    // dynamic query builders
    val named = likeCount("SELECT * FROM people WHERE name = 'Bowen Leon'")
    assert(named > 0)
    // signed numbers and numbers beyond the Long range
    assertEquals(likeCount("SELECT * FROM people WHERE -1 = -1"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE 0 > -1"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE -2 > -1"), 0)
    assertEquals(likeCount("SELECT * FROM people WHERE 99999999999999999999 > 1"), all)
    // strings compare by their UTF-8 bytes
    assertEquals(likeCount("SELECT * FROM people WHERE 'b' > 'a'"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE 'a' > 'b'"), 0)
    // U+FFFD is above U+1F600 in UTF-16 but below it in UTF-8 (the order of MongoDB)
    val emoji = new String(Character.toChars(0x1f600))
    val bmp   = new String(Character.toChars(0xfffd))
    assertEquals(likeCount(s"SELECT * FROM people WHERE '$emoji' > '$bmp'"), all)
    assertEquals(likeCount(s"SELECT * FROM people WHERE '$bmp' > '$emoji'"), 0)
    // a double beyond the double range is folded (or rejected), never a NumberFormatException
    // doubles fold from their source text: as doubles both sides of 1e400 > 1e399 would be Infinity
    assertEquals(likeCount("SELECT * FROM people WHERE 1e400 > 1"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE 1e400 > 1e399"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE -1e400 < 1"), all)
    assertEquals(likeCount("SELECT * FROM people WHERE 1 = 1 AND name = 'Bowen Leon'"), named)
    assertEquals(likeCount("SELECT * FROM people WHERE 1 = 0 OR name = 'Bowen Leon'"), named)
  }

  test("LIKE matches with percent wildcard") {
    assertEquals(likeCount("select * from people where name like 'Massey%'"), 1)
  }

  test("LIKE is anchored") {
    assertEquals(likeCount("select * from people where name like 'Sears'"), 0)
    assertEquals(likeCount("select * from people where name like '%Sears'"), 1)
  }

  test("LIKE underscore matches exactly one char") {
    assertEquals(likeCount("select * from people where name like 'Mass_y Sears'"), 1)
    assertEquals(likeCount("select * from people where name like 'Mass__y Sears'"), 0)
  }

  test("LIKE escapes regex metacharacters") {
    assertEquals(likeCount("select * from people where name like '%.%'"), 0)
    assertEquals(likeCount("select * from people where name like '(a|b)%'"), 0)
  }

  test("LIKE matches values containing line breaks (dot matches newlines)") {
    val collectionName = "like-newline-test"
    val dao            = TestDatabase.provider.dao(collectionName)
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("text" -> "first line\nfoo bar\nlast line")).result()
    try assertEquals(likeCount("select * from `like-newline-test` where text like '%foo%'"), 1)
    finally dao.drop().result()
  }

  test("NOT LIKE") {
    val total = likeCount("select * from people")
    assertEquals(likeCount("select * from people where name not like 'Massey%'"), total - 1)
  }

  test("LIKE with many percent signs completes quickly (no ReDoS)") {
    val start = System.currentTimeMillis()
    assertEquals(likeCount("select * from people where name like '%%%%%%%%%%%%%%%%%%%%x'"), 0)
    assert(System.currentTimeMillis() - start < 2000)
  }

  test("likeToRegex collapses percent runs, maps underscore and escapes the rest") {
    assertEquals(MongoSqlQueryHolder.likeToRegex("a%%_.b"), "^a.*.\\.b\\z")
    assertEquals(MongoSqlQueryHolder.likeToRegex("O'Neil%"), "^O'Neil")
  }

  test("likeToRegex honours the escape character") {
    assertEquals(MongoSqlQueryHolder.likeToRegex("a!%b!_c!!d%", Some('!')), "^a%b_c!d")
    assertEquals(MongoSqlQueryHolder.likeToRegex("a!!.b", Some('!')), "^a!\\.b\\z")
    intercept[IllegalArgumentException](MongoSqlQueryHolder.likeToRegex("!a", Some('!')))
    intercept[IllegalArgumentException](MongoSqlQueryHolder.likeToRegex("a!", Some('!')))
  }

  test("LIKE ... ESCAPE matches the escaped wildcard literally") {
    TestDatabase.provider.dao("like-escape-test").drop().resultList()
    MongoSqlQueryHolder("insert into `like-escape-test` (name) values ('a%b'), ('axb'), ('a_b')").run(TestDatabase.provider).resultList()
    assertEquals(likeCount("select * from `like-escape-test` where name like 'a!%b' escape '!'"), 1)
    assertEquals(likeCount("select * from `like-escape-test` where name like 'a!_b' escape '!'"), 1)
    assertEquals(likeCount("select * from `like-escape-test` where name like 'a_b' escape '!'"), 3)
    assertEquals(likeCount("select * from `like-escape-test` where name not like 'a!%b' escape '!'"), 2)
    assertEquals(likeCount("select * from `like-escape-test` where name like 'a$%b' escape '$'"), 1)
    TestDatabase.provider.dao("like-escape-test").drop().resultList()
  }

  test("LIKE with a quote as escape character works") {
    TestDatabase.provider.dao("like-escape-quote-test").drop().resultList()
    try {
      MongoSqlQueryHolder("insert into `like-escape-quote-test` (name) values ('a%b'), ('axb')").run(TestDatabase.provider).resultList()
      assertEquals(likeCount("select * from `like-escape-quote-test` where name like 'a''%b' escape ''''"), 1)
    }
    finally
      TestDatabase.provider.dao("like-escape-quote-test").drop().resultList()
  }

  test("LIKE ESCAPE followed by an ordinary character or at the end of the pattern is rejected") {
    intercept[IllegalArgumentException](likeCount("select * from people where name like '!a%' escape '!'"))
    intercept[IllegalArgumentException](likeCount("select * from people where name like 'a%!' escape '!'"))
  }

  test("LIKE ESCAPE with more than one character is rejected") {
    intercept[IllegalArgumentException](likeCount("select * from people where name like 'a%' escape '!!'"))
  }

  test("LIKE uses the unescaped literal (doubled quote)") {
    TestDatabase.provider.dao("like-quote-test").drop().resultList()
    MongoSqlQueryHolder("insert into `like-quote-test` (name) values ('O''Neil Jr')").run(TestDatabase.provider).resultList()
    assertEquals(likeCount("select * from `like-quote-test` where name like 'O''Neil%'"), 1)
    assertEquals(likeCount("select * from `like-quote-test` where name like 'O''Nei_ Jr'"), 1)
    TestDatabase.provider.dao("like-quote-test").drop().resultList()
  }

  test("simple sql") {
    // #region initialize-query-holder
    val queryConverter = MongoSqlQueryHolder("select id, guid, name, age, balance from people where age < 30 order by id asc")
    // #endregion initialize-query-holder
    // #region query-holder-run
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    // #endregion query-holder-run
    assertEquals(selectResponse.size, 99)
    assertEquals(selectResponse.head.getInteger("age").toInt, 25)
    assertEquals(selectResponse.head.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
  }

  test("simple sql with schema") {
    val queryConverter = MongoSqlQueryHolder("select * from `mongocamp-unit-test`.`people`")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    // #region extract-collection
    assertEquals(queryConverter.getCollection, "mongocamp-unit-test:people")
    // #endregion extract-collection
    assertEquals(selectResponse.size, 200)
    assertEquals(selectResponse.head.getString("name"), "Cheryl Hoffman")
    assertEquals(selectResponse.head.getLong("id").toInt, 0)
  }

  test("sql with in query") {
    val queryConverter = MongoSqlQueryHolder("select id, guid, name, age, balance from people where age in (30, 18, 25, 22) order by id asc")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 41)
    assertEquals(selectResponse.head.getInteger("age").toInt, 25)
    assertEquals(selectResponse.head.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
  }

  test("sql with not in query") {
    val queryConverter = MongoSqlQueryHolder("select id, guid, name, age, balance from people where age not in (30, 18, 25, 22) order by id asc")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 159)
    assertEquals(selectResponse.head.getInteger("age").toInt, 40)
    assertEquals(selectResponse.head.getString("guid"), "6ee53e07-2e61-48cd-9bc9-b3505a0438f3")
  }

  test("and sql") {
    val queryConverter = MongoSqlQueryHolder("select id, guid, name, age, balance from people where age < 30 and (age < 30 or age > 30) order by id asc")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 99)
    assertEquals(selectResponse.head.getInteger("age").toInt, 25)
    assertEquals(selectResponse.head.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
  }

  test("and with count") {
    val queryConverter = MongoSqlQueryHolder("select count(*) as anz from people where age < 30 and (age < 30 or age > 30) order by id asc")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.head.getInteger("anz").toInt, 99)
    assertEquals(queryConverter.getCollection, "people")
    // #region select-keys
    assertEquals(queryConverter.getKeysFromSelect, List("anz"))
    // #endregion select-keys
    // #region has-function-call
    assertEquals(queryConverter.hasFunctionCallInSelect, true)
    // #endregion has-function-call
  }

  test("simple select all sql") {
    val queryConverter = MongoSqlQueryHolder("select * from people where age < 30 order by id asc")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 99)
    assertEquals(selectResponse.head.getInteger("age").toInt, 25)
    assertEquals(selectResponse.head.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
  }

  test("simple select between") {
    val queryConverter = MongoSqlQueryHolder("select age, guid as internal from people where balance BETWEEN 1500 AND 2000")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 41)
    assertEquals(selectResponse.head.getInteger("age").toInt, 40)
    assertEquals(selectResponse.head.getString("internal"), "6ee53e07-2e61-48cd-9bc9-b3505a0438f3")
  }

  test("simple select not between") {
    val queryConverter = MongoSqlQueryHolder("select age, guid as internal from people where balance not BETWEEN 1500 AND 2000")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 159)
    assertEquals(selectResponse.head.getInteger("age").toInt, 25)
    assertEquals(selectResponse.head.getString("internal"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
  }

  test("search with with number in string") {
    val queryConverter = MongoSqlQueryHolder(
      "select p1.id, p1.guid, p1.name, p2.age, p2.balance from people as p1 join people as p2 on p1.id = p2.id where p2.age < 30 order by p2.id asc"
    )
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 99)
    val document = selectResponse.head
    assertEquals(document.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
    assertEquals(document.getInteger("age").toInt, 25)
  }

  test("search on join without on expression") {
    val queryConverter = MongoSqlQueryHolder(
      "select p1.id, p1.guid, p1.name, p2.age, p2.balance from people as p1, people as p2 where p1.id = p2.id and p2.age < 30 order by p2.id asc"
    )
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 99)
    val document = selectResponse.head
    assertEquals(document.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
    assertEquals(document("p2").asInstanceOf[BsonDocument].getInt32("age").getValue, 25)
  }

  test("is not null") {
    val queryConverter = MongoSqlQueryHolder("select * from people where age is not null")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 200)
    val document = selectResponse.head
    assertEquals(document.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
    assertEquals(document.getInteger("age").toInt, 25)
  }

  test("is null") {
    val queryConverter = MongoSqlQueryHolder("select * from people where blubber is null")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 200)
    val document = selectResponse.head
    assertEquals(document.getString("guid"), "a17be99a-8913-4bb6-8f14-16d4fa1b3559")
    assertEquals(document.getInteger("age").toInt, 25)
  }

  test("only count") {
    val queryConverter = MongoSqlQueryHolder("select count(*) as tmp, sum(age) from people;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 1)
    val document = selectResponse.head
    assertEquals(document.getInteger("tmp").toInt, 200)
    assertEquals(document.getInteger("sum(age)").toInt, 5961)
  }

  test("group by with count") {
    val queryConverter = MongoSqlQueryHolder("select age, count(*) as tmp, sum(age) from people group by age order by age;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 21)
    val document = selectResponse.head
    assertEquals(document.getInteger("age").toInt, 20)
    assertEquals(document.getInteger("tmp").toInt, 4)
  }

  test("having filter") {
    val queryConverter = MongoSqlQueryHolder("select age, count(*) as tmp, sum(age) from people group by age having count(*) > 10 order by age;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 9)
    val document = selectResponse.head
    assertEquals(document.getInteger("age").toInt, 21)
    assertEquals(document.getInteger("tmp").toInt, 11)
  }

  test("with limit 5") {
    val queryConverter = MongoSqlQueryHolder("select age, count(*) as tmp, sum(age) from people group by age having count(*) > 10 order by age limit 5;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 5)
    val document = selectResponse.head
    assertEquals(document.getInteger("age").toInt, 21)
    assertEquals(document.getInteger("tmp").toInt, 11)
  }

  test("with limit 5 and offset 10") {
    val queryConverter =
      MongoSqlQueryHolder("select age, count(*) as tmp, sum(age) from people group by age having count(*) > 10 order by age limit 5 offset 5;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 4)
    val document = selectResponse.head
    assertEquals(document.getInteger("age").toInt, 27)
    assertEquals(document.getInteger("tmp").toInt, 12)
    assertEquals(document.getInteger("sum(age)").toInt, 324)
  }

  test("distinct query") {
    val queryConverter = MongoSqlQueryHolder("select distinct favoriteFruit, count(*) from people order by count(*) desc;")
    val selectResponse = queryConverter.run(TestDatabase.provider).resultList()
    assertEquals(selectResponse.size, 3)
    val document = selectResponse.head
    assertEquals(document.getString("favoriteFruit"), "strawberry")
    assertEquals(document.getInteger("count(*)").toInt, 71)
    assertEquals(selectResponse.map(_.getString("favoriteFruit")), List("strawberry", "apple", "banana"))
  }

  private def withDefaultTimeZone(zoneId: String)(f: => Unit): Unit = {
    val defaultTimeZone = TimeZone.getDefault
    try {
      TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
      f
    }
    finally TimeZone.setDefault(defaultTimeZone)
  }

  private def names(sql: String): List[String] = {
    MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().map(_.getString("name"))
  }

  test("sql with timestamp literal") {
    assertEquals(names("select name from people where registered = TIMESTAMP '2014-04-19T22:44:27Z'"), List("Latasha Mcmillan"))
    assertEquals(names("select name from people where registered = TIMESTAMP '2014-04-19T22:44:27.000Z'"), List("Latasha Mcmillan"))
    assertEquals(names("select name from people where registered = TIMESTAMP '2014-04-20T00:44:27+02:00'"), List("Latasha Mcmillan"))
  }

  test("sql with timestamp literal without offset uses the default time zone") {
    withDefaultTimeZone("UTC") {
      assertEquals(names("select name from people where registered = TIMESTAMP '2014-04-19 22:44:27'"), List("Latasha Mcmillan"))
    }
    withDefaultTimeZone("Asia/Tokyo") {
      assertEquals(names("select name from people where registered = TIMESTAMP '2014-04-20T07:44:27'"), List("Latasha Mcmillan"))
    }
  }

  test("sql with date literal uses the default time zone") {
    withDefaultTimeZone("UTC") {
      assertEquals(names("select name from people where registered >= DATE '2014-04-19' and registered < DATE '2014-04-20'").size, 3)
    }
  }

  test("sql with invalid timestamp literal") {
    intercept[Exception](names("select name from people where registered = TIMESTAMP 'no date'"))
  }

  // --- table.* / aliases next to * (Task 11) ---

  private val personFields = List(
    "_id",
    "id",
    "guid",
    "isActive",
    "balance",
    "picture",
    "age",
    "name",
    "gender",
    "email",
    "phone",
    "address",
    "about",
    "registered",
    "tags",
    "friends",
    "greeting",
    "favoriteFruit"
  )

  private def withOrders[T](body: => T): T = {
    val dao = TestDatabase.provider.dao("t11_orders")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("oid" -> 77, "pid" -> 1, "total" -> 10, "note" -> "first")).result()
    try body
    finally dao.drop().result()
  }

  private def rows(sql: String) = MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList()

  // the rows of a query without the sub-documents of the aliases (the output columns only)
  private def withoutAliases(sql: String, aliases: String*) =
    rows(sql).map(
      d =>
        d.toList
          .filterNot(
            e => aliases.contains(e._1)
          )
          .foldLeft(new org.bson.BsonDocument())(
            (b, e) => b.append(e._1, e._2)
          )
          .toJson
    )

  private def renamedKeys(sql: String, renames: (String, String)*) =
    rows(sql).map(
      d =>
        d.toList
          .foldLeft(new org.bson.BsonDocument())(
            (b, e) => b.append(renames.toMap.getOrElse(e._1, e._1), e._2)
          )
          .toJson
    )

  test("a quoted alias with a dot returns the same rows and labels as a plain alias") {
    def run(alias: String) = s"select $alias.name, $alias.age from people $alias where $alias.age > 30 order by $alias.id"
    val plain              = renamedKeys(run("p"), "p" -> "a.b")
    assert(plain.nonEmpty)
    val dotted = rows(run("\"a.b\""))
    assertEquals(dotted.map(_.toJson()), plain)
    assertEquals(dotted.head.keys.toSet.filterNot(_ == "a.b"), Set("name", "age"))
    assert(
      dotted.forall(
        _.keys.forall(
          k => !k.contains('\u2024')
        )
      )
    )
    assertEquals(withoutAliases(run("\"a.b\""), "a.b"), withoutAliases(run("p"), "p"))
  }

  test("identifiers, keywords and functions are folded without the default locale (Turkish)") {
    val queries = List(
      "SELECT MIN(age) AS lo, MAX(age) AS hi, COUNT(*) AS c, Avg(age) AS av FROM people",
      "select count(*) as c, MIN(age) as lo from people where age > 30 group by gender order by gender",
      "SELECT \"I.B\".name AS NAME, \"i.b\".age FROM people \"I.B\" WHERE \"I.B\".age > 30 ORDER BY \"I.B\".id",
      "SELECT TRIM(BOTH ' ' FROM name) AS t, UPPER(name) AS u, LOWER(name) AS l FROM people ORDER BY id LIMIT 3"
    )
    val expected = queries.map(
      q => rows(q).map(_.toJson())
    )
    assert(expected.forall(_.nonEmpty))
    val previous = java.util.Locale.getDefault
    try {
      java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr"))
      queries.zip(expected).foreach {
        case (q, e) => assertEquals(rows(q).map(_.toJson()), e, q)
      }
    }
    finally java.util.Locale.setDefault(previous)
  }

  test("a quoted alias with a dot on a joined table works in ON, select and where") {
    withOrders {
      val dotted = rows("select \"a.b\".name, \"o.x\".total from people \"a.b\" join t11_orders \"o.x\" on \"a.b\".id = \"o.x\".pid where \"a.b\".id = 1")
      val plain  = renamedKeys("select p.name, o.total from people p join t11_orders o on p.id = o.pid where p.id = 1", "p" -> "a.b", "o" -> "o.x")
      assertEquals(plain.size, 1)
      assertEquals(dotted.map(_.toJson()), plain)
      assertEquals(dotted.head.keys.toSet.filterNot(Set("a.b", "o.x")), Set("name", "total"))
      assert(
        dotted.forall(
          _.keys.forall(
            k => !k.contains('\u2024')
          )
        )
      )
    }
  }

  test("a dotted alias works in WHERE on the joined table, ORDER BY, GROUP BY and HAVING of a join") {
    withOrders {
      val joined = " from people \"a.b\" join t11_orders \"o.x\" on \"a.b\".id = \"o.x\".pid"
      val plain  = " from people p join t11_orders o on p.id = o.pid"
      assertEquals(
        withoutAliases("select \"a.b\".name, \"o.x\".total" + joined + " where \"o.x\".total > 5 order by \"o.x\".total desc, \"a.b\".name", "a.b", "o.x"),
        withoutAliases("select p.name, o.total" + plain + " where o.total > 5 order by o.total desc, p.name", "p", "o")
      )
      val grouped =
        withoutAliases("select \"a.b\".name, count(*) as c" + joined + " group by \"a.b\".name having count(*) > 0 order by \"a.b\".name", "a.b", "o.x")
      assertEquals(grouped, withoutAliases("select p.name, count(*) as c" + plain + " group by p.name having count(*) > 0 order by p.name", "p", "o"))
      assertEquals(grouped.size, 1)
      val groupedRows = rows("select \"a.b\".name, count(*) as c" + joined + " group by \"a.b\".name having count(*) > 0 order by \"a.b\".name")
      val plainRows   = rows("select p.name, count(*) as c" + plain + " group by p.name having count(*) > 0 order by p.name")
      assertEquals(groupedRows.head.keys.toSet, plainRows.head.keys.toSet)
      assert(
        groupedRows.forall(
          _.keys.forall(
            k => !k.contains('\u2024') && k != "a.b" && k != "o.x"
          )
        )
      )
    }
  }

  test("a dotted alias with * and alias.*") {
    val star = rows("select \"a.b\".* from people \"a.b\" where \"a.b\".id = 1").head
    assertEquals(star.keys.toList.sorted, personFields.sorted)
    assertEquals(star.getString("name"), "Bowen Leon")
    assertEquals(rows("select \"A.B\".* from people \"a.b\" where \"a.b\".id = 1").head.keys.toList.sorted, personFields.sorted)
    assertEquals(rows("select * from people \"a.b\" where id = 1").head.keys.toList.sorted, personFields.sorted)
    withOrders {
      val doc = rows("select \"o.x\".* from people \"a.b\" join t11_orders \"o.x\" on \"a.b\".id = \"o.x\".pid where \"a.b\".id = 1").head
      assertEquals(doc.keys.toList.sorted, List("_id", "note", "oid", "pid", "total"))
    }
  }

  test("once a dotted alias is declared, \"a.b\".name and a.b.name are the same column") {
    val expected = rows("select p.name from people p where p.id = 1").map(_.toJson()).map(_.replace("\"p\"", "\"a.b\""))
    assertEquals(expected.size, 1)
    val quoted   = rows("select \"a.b\".name from people \"a.b\" where \"a.b\".id = 1").map(_.toJson())
    val unquoted = rows("select a.b.name from people \"a.b\" where \"a.b\".id = 1").map(_.toJson())
    assertEquals(quoted, expected)
    assertEquals(unquoted, expected)
    assertEquals(rows("select a.b.name from people \"a.b\" where a.b.id = 1").map(_.toJson()), expected)
  }

  test("an unquoted a.b.* with the alias a.b is the star of the alias") {
    val expected = rows("select \"a.b\".* from people \"a.b\" where \"a.b\".id = 1").map(_.toJson())
    assertEquals(expected.size, 1)
    assertEquals(rows("select a.b.* from people \"a.b\" where \"a.b\".id = 1").map(_.toJson()), expected)
    assertEquals(rows("select a.b.* from people \"a.b\" where a.b.id = 1").map(_.toJson()), expected)
  }

  test("a declared dotted alias also hides the nested path of a shorter alias: a.b.total reads the column total of \"a.b\"") {
    withOrders {
      val doc = rows("select a.b.total from people a join t11_orders \"a.b\" on a.id = \"a.b\".pid where a.id = 1").head
      assertEquals(doc.getInteger("total").toInt, 10)
      assertEquals(doc.keys.toSet.filterNot(Set("a", "a.b")), Set("total"))
    }
  }

  test("a dotted alias does not shadow the shorter alias a: the longest qualifier wins and labels drop the alias") {
    withOrders {
      val doc = rows("select \"a.b\".total, a.name from people a join t11_orders \"a.b\" on a.id = \"a.b\".pid where a.id = 1").head
      assertEquals(doc.keys.toSet.filterNot(Set("a", "a.b")), Set("total", "name"))
      assertEquals(doc.getInteger("total").toInt, 10)
    }
  }

  test("a dotted alias with LEFT JOIN, USING and a literal alias with the internal name") {
    withKeyTables {
      assertEquals(
        keyRows("select l.name as name, \"r.x\".v as v from t27b_left l left join t27b_right \"r.x\" on l.k = \"r.x\".k order by name"),
        List(("a", Some("r1")), ("b", None), ("m", None), ("n", None))
      )
      val leftRows = rows("select l.name as name, \"r.x\".v as v from t27b_left l left join t27b_right \"r.x\" on l.k = \"r.x\".k order by name")
      assert(
        leftRows.forall(
          _.keys.forall(
            k => !k.contains('\u2024')
          )
        )
      )
      assert(leftRows.forall(_.get("r.x").forall(!_.isNull)), leftRows.map(_.toJson()).toString)
      assertEquals(
        keyRows("select \"l.x\".name as name, \"r.x\".v as v from t27b_left \"l.x\" left join t27b_right \"r.x\" using (k) order by name"),
        List(("a", Some("r1")), ("b", None), ("m", None), ("n", None))
      )
      assertEquals(
        keyRows(
          "select \"l.x\".name as name, \"l\u2024x\".v as v from t27b_left \"l.x\" join t27b_right \"l\u2024x\" on \"l.x\".k = \"l\u2024x\".k order by name"
        ),
        List(("a", Some("r1")))
      )
      val collisionRows = rows("select \"l.x\".name as name from t27b_left \"l.x\" join t27b_right \"l\u2024x\" on \"l.x\".k = \"l\u2024x\".k")
      assert(
        collisionRows.forall(
          _.keys.forall(
            k => !k.endsWith("\u2024x\u2024")
          )
        ),
        collisionRows.map(_.toJson()).toString
      )
    }
  }

  test("p.* in a join returns only the fields of p") {
    withOrders {
      val doc = rows("select p.* from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(doc.keys.toList.sorted, personFields.sorted)
      assertEquals(doc.getString("name"), "Bowen Leon")
    }
  }

  test("o.* in a join returns only the fields of the joined collection") {
    withOrders {
      val doc = rows("select o.* from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(doc.keys.toList.sorted, List("_id", "note", "oid", "pid", "total"))
      assertEquals(doc.getInteger("total").toInt, 10)
    }
  }

  test("p.* next to a column of the joined collection") {
    withOrders {
      val doc = rows("select p.*, o.total from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(doc.keys.toList.sorted, (personFields :+ "total").sorted)
      assertEquals(doc.getInteger("total").toInt, 10)
    }
  }

  test("p.* next to an alias of a joined column applies the alias") {
    withOrders {
      val doc = rows("select p.*, o.total as amount from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(doc.keys.toList.sorted, (personFields :+ "amount").sorted)
      assertEquals(doc.getInteger("amount").toInt, 10)
    }
  }

  test("p.* next to an alias of its own column applies the alias") {
    val doc = rows("select p.*, p.name as n from people p where p.id = 1").head
    assertEquals(doc.getString("n"), "Bowen Leon")
    assertEquals(doc.keys.toList.sorted, (personFields :+ "n").sorted)
  }

  test("* next to an alias applies the alias") {
    val doc = rows("select *, name as n from people where id = 1").head
    assertEquals(doc.getString("n"), "Bowen Leon")
    assertEquals(doc.getString("name"), "Bowen Leon")
    assertEquals(doc.keys.toList.sorted, (personFields :+ "n").sorted)
  }

  test("an alias that collides with an expanded field replaces its value (later item wins)") {
    val doc = rows("select p.*, p.age as name from people p where p.id = 1").head
    assertEquals(doc.getInteger("name").toInt, 25)
    assertEquals(doc.keys.toList.count(_ == "name"), 1)
  }

  test("characterization: p.* of a single aliased table keeps _id and the fields") {
    val doc = rows("select p.* from people p where p.id = 1").head
    assert(doc.contains("_id"))
    assertEquals(doc.getString("name"), "Bowen Leon")
  }

  test("characterization: a qualified column is returned under its plain name") {
    val doc = rows("select p.name from people p where p.id = 1").head
    assertEquals(doc.getString("name"), "Bowen Leon")
  }

  test("getSelectColumns lists labels and star markers in select order") {
    assertEquals(MongoSqlQueryHolder("select p.*, p.name as n, p.age from people p").getSelectColumns, List("p.*", "n", "age"))
    assertEquals(MongoSqlQueryHolder("select *, name from people").getSelectColumns, List("*", "name"))
  }

  // --- fix round 1 ---

  test("two columns with the same label after stripping the qualifier are ambiguous") {
    withOrders {
      val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("select p.name, o.name from people p join t11_orders o on p.id = o.pid"))
      assert(e.getMessage.contains("ambiguous column 'name', use an alias"), e.getMessage)
    }
  }

  test("an alias resolves the ambiguity") {
    withOrders {
      val doc = rows("select p.id, o.total as name from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(doc.getInteger("name").toInt, 10)
    }
  }

  test("the same column twice is not ambiguous") {
    assertEquals(rows("select p.name, p.name from people p where p.id = 1").head.getString("name"), "Bowen Leon")
  }

  test("an alias before * is overwritten by the field of * (later item wins)") {
    val doc = rows("select name as age, * from people where id = 1").head
    assertEquals(doc.getInteger("age").toInt, 25)
    assertEquals(doc.getString("name"), "Bowen Leon")
  }

  test("an alias after * overwrites the field of * (later item wins)") {
    val doc = rows("select *, name as age from people where id = 1").head
    assertEquals(doc.getString("age"), "Bowen Leon")
  }

  test("select * of a joined table expands every table in FROM order, the later table wins and no alias documents remain") {
    withOrders {
      val doc = rows("select * from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(doc.keys.toList.sorted, (personFields ++ List("note", "oid", "pid", "total")).distinct.sorted)
      assertEquals(doc("_id"), rows("select o.* from people p join t11_orders o on p.id = o.pid where p.id = 1").head("_id"))
      assertEquals(doc.getString("name"), "Bowen Leon")
    }
  }

  test("select * of a self join has no nested alias documents") {
    val doc = rows("select * from people p1 join people p2 on p1.id = p2.id where p1.id = 1").head
    assertEquals(doc.keys.toList.sorted, personFields.sorted)
  }

  test("characterization: select * of a plain table returns the fields only") {
    assertEquals(rows("select * from people where id = 1").head.keys.toList.sorted, personFields.sorted)
    assertEquals(rows("select * from people p where p.id = 1").head.keys.toList.sorted, personFields.sorted)
  }

  test("a column qualified with the unaliased table name is read from the plain field") {
    val doc = rows("select people.name from people where id = 1").head
    assertEquals(doc.getString("name"), "Bowen Leon")
    val aliased = rows("select people.name as n from people where id = 1").head
    assertEquals(aliased.getString("n"), "Bowen Leon")
  }

  test("p.*, o.* merges fields of the same name, the later table wins") {
    withOrders {
      val doc = rows("select p.*, o.* from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(doc("_id"), rows("select o.* from people p join t11_orders o on p.id = o.pid where p.id = 1").head("_id"))
      assertEquals(doc.getInteger("total").toInt, 10)
      assertEquals(doc.getString("name"), "Bowen Leon")
    }
  }

  test("an expression next to t.* is rejected") {
    List("select p.*, 1 as one from people p", "select p.*, age + 1 as next from people p", "select *, upper(name) as u from people").foreach {
      sql =>
        val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("next to *"), e.getMessage)
    }
  }

  test("an unknown qualifier of t.* is rejected") {
    val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("select x.* from people p"))
    assert(e.getMessage.contains("unknown table or alias x"), e.getMessage)
  }

  // --- fix round 2: unaliased tables in joins, qualified GROUP BY keys ---

  private val orderFields = List("_id", "note", "oid", "pid", "total")

  test("join with unaliased tables resolves the qualifiers of ON and WHERE") {
    withOrders {
      val result = rows("select * from people join t11_orders on people.id = t11_orders.pid where people.id = 1")
      assertEquals(result.size, 1)
      assertEquals(result.head.keys.toList.sorted, (personFields ++ orderFields).distinct.sorted)
      assertEquals(result.head.getInteger("total").toInt, 10)
      assertEquals(result.head.getString("name"), "Bowen Leon")
    }
  }

  test("people.* and t11_orders.* of a join with unaliased tables") {
    withOrders {
      val sql = "from people join t11_orders on people.id = t11_orders.pid where people.id = 1"
      assertEquals(rows(s"select people.* $sql").head.keys.toList.sorted, personFields.sorted)
      assertEquals(rows(s"select t11_orders.* $sql").head.keys.toList.sorted, orderFields.sorted)
      val doc = rows(s"select people.name, t11_orders.total $sql").head
      assertEquals(doc.getString("name"), "Bowen Leon")
      assertEquals(doc.getInteger("total").toInt, 10)
    }
  }

  test("join without ON expression and unaliased tables") {
    withOrders {
      val doc = rows("select people.name, t11_orders.total from people, t11_orders where people.id = t11_orders.pid and people.id = 1").head
      assertEquals(doc.getString("name"), "Bowen Leon")
      assertEquals(doc.getInteger("total").toInt, 10)
    }
  }

  test("join with an unaliased base table and an aliased joined table and the other way round") {
    withOrders {
      val a = rows("select people.name, o.total from people join t11_orders o on people.id = o.pid where people.id = 1").head
      assertEquals(a.getInteger("total").toInt, 10)
      val b = rows("select p.name, t11_orders.total from people p join t11_orders on p.id = t11_orders.pid where p.id = 1").head
      assertEquals(b.getInteger("total").toInt, 10)
      assertEquals(
        rows("select * from people p join t11_orders on p.id = t11_orders.pid where p.id = 1").head.keys.toList.sorted,
        (personFields ++ orderFields).distinct.sorted
      )
    }
  }

  test("GROUP BY a qualified key") {
    List(
      "select p.age, count(*) as cnt from people p group by p.age",
      "select people.age, count(*) as cnt from people group by people.age",
      "select p.age, count(*) as cnt from people p group by p.age order by p.age"
    ).foreach {
      sql =>
        val result = rows(sql)
        assertEquals(result.size, 21, sql)
        assertEquals(result.map(_.keys.toList.filterNot(_ == "_id").sorted).distinct, List(List("age", "cnt")), sql)
        assertEquals(result.map(_.getInteger("cnt").toInt).sum, 200, sql)
    }
    assertEquals(MongoSqlQueryHolder("select p.age, count(*) from people p group by p.age").getSelectColumns, List("age", "count(*)"))
  }

  test("GROUP BY a qualified key with an alias") {
    val result = rows("select p.age as a, count(*) as cnt from people p group by p.age")
    assertEquals(result.size, 21)
    assertEquals(result.map(_.keys.toList.filterNot(_ == "_id").sorted).distinct, List(List("a", "cnt")))
  }

  // --- fix round 3: unqualified columns with an aliased or joined FROM clause ---

  test("unqualified columns next to * read their value with an aliased FROM clause") {
    assertEquals(rows("select *, name as n from people p where p.id = 1").head.getString("n"), "Bowen Leon")
    assertEquals(rows("select name as nm, * from people p where p.id = 1").head.getString("nm"), "Bowen Leon")
    assertEquals(rows("select p.*, name as n from people p where p.id = 1").head.getString("n"), "Bowen Leon")
    assertEquals(rows("select p.*, age from people p where p.id = 1").head.getInteger("age").toInt, 25)
  }

  test("unqualified columns next to * read their value with a join") {
    withOrders {
      assertEquals(rows("select *, total as t from people join t11_orders on people.id = t11_orders.pid where people.id = 1").head.getInteger("t").toInt, 10)
      assertEquals(rows("select p.*, total as t from people p join t11_orders o on p.id = o.pid where p.id = 1").head.getInteger("t").toInt, 10)
    }
  }

  test("unqualified columns without * read their value with an aliased FROM clause or a join") {
    val doc = rows("select name from people p where p.id = 1").head
    assertEquals(doc.getString("name"), "Bowen Leon")
    assertEquals(rows("select name as n, age from people p where p.id = 1").head.getString("n"), "Bowen Leon")
    withOrders {
      val joined = rows("select name, total as t from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(joined.getString("name"), "Bowen Leon")
      assertEquals(joined.getInteger("t").toInt, 10)
    }
  }

  test("the same column qualified and unqualified is not ambiguous") {
    val doc = rows("select p.name, name from people p where p.id = 1").head
    assertEquals(doc.getString("name"), "Bowen Leon")
    assertEquals(doc.keys.toList.filterNot(_ == "_id").count(_ == "name"), 1)
  }

  test("the table name is not a qualifier once the table has an alias") {
    val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("select people.name from people p"))
    assert(e.getMessage.contains("unknown table or alias people"), e.getMessage)
  }

  // --- fix round 4: one column resolver for every clause ---

  private val r4Orders = "t11r4_orders"
  private val r4Join   = s"from people p join $r4Orders o on p.id = o.pid"

  // people 1 (age 25) has two orders, people 2 (age 40) and 3 (age 24) one each; orders also have an `age` field
  private def withR4Orders[T](body: => T): T = {
    val dao = TestDatabase.provider.dao(r4Orders)
    dao.drop().result()
    List((1, 1, 10, 5), (2, 1, 20, 5), (3, 2, 30, 6), (4, 3, 40, 6)).foreach {
      case (oid, pid, total, age) =>
        dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("oid" -> oid, "pid" -> pid, "total" -> total, "age" -> age)).result()
    }
    try body
    finally dao.drop().result()
  }

  private def num(doc: org.mongodb.scala.Document, key: String): Long = doc(key).asNumber().longValue()

  private def values(sql: String, keys: String*): List[List[Long]] = rows(sql).map(
    doc => keys.toList.map(num(doc, _))
  )

  test("WHERE and ORDER BY with an unqualified column on an aliased table") {
    val expected = values("select id from people where age > 30 order by id", "id")
    assertEquals(expected.size, 84)
    assertEquals(values("select id from people p where age > 30 order by id", "id"), expected)
    assertEquals(values("select p.id from people p where age > 30 order by p.id", "id"), expected)
    assertEquals(
      rows("select name from people p order by name").map(_.getString("name")),
      rows("select name from people order by name").map(_.getString("name"))
    )
  }

  test("WHERE with the table name as qualifier of an unaliased table") {
    assertEquals(
      values("select id from people where people.age > 30 order by people.id", "id"),
      values("select id from people where age > 30 order by id", "id")
    )
  }

  test("WHERE and ORDER BY with unqualified columns in a join read the merged row") {
    withR4Orders {
      assertEquals(values(s"select o.oid $r4Join where total > 15 order by total desc", "oid"), List(List(4L), List(3L), List(2L)))
      assertEquals(values(s"select o.oid $r4Join where name = 'Bowen Leon' order by oid", "oid"), List(List(1L), List(2L)))
      // the later table wins: `age` of the orders
      assertEquals(values(s"select o.oid $r4Join where age = 5 order by oid", "oid"), List(List(1L), List(2L)))
      assertEquals(values(s"select o.oid $r4Join where p.age = 25 order by o.oid", "oid"), List(List(1L), List(2L)))
    }
  }

  test("GROUP BY with an unqualified key and aggregate argument on an aliased table") {
    val expected = values("select age, count(*) as cnt, sum(age) as s from people group by age order by age", "age", "cnt", "s")
    assertEquals(expected.size, 21)
    assertEquals(values("select age, count(*) as cnt, sum(age) as s from people p group by age order by age", "age", "cnt", "s"), expected)
    assertEquals(values("select p.age, count(*) as cnt, sum(p.age) as s from people p group by p.age order by p.age", "age", "cnt", "s"), expected)
    assertEquals(values("select age, count(*) as cnt, sum(age) as s from people p group by p.age order by age", "age", "cnt", "s"), expected)
  }

  test("GROUP BY a qualified key sorts by the qualified ORDER BY key") {
    val ascending = values("select age, count(*) as cnt from people group by age order by age", "age", "cnt")
    assertEquals(values("select p.age, count(*) as cnt from people p group by p.age order by p.age", "age", "cnt"), ascending)
    assertEquals(values("select p.age, count(*) as cnt from people p group by p.age order by p.age desc", "age", "cnt"), ascending.reverse)
    assertEquals(values("select people.age, count(*) as cnt from people group by people.age order by people.age desc", "age", "cnt"), ascending.reverse)
  }

  test("HAVING with a constant comparison of two literals") {
    val groups = likeCount("select age, count(*) as cnt from people group by age")
    assert(groups > 0)
    assertEquals(likeCount("select age, count(*) as cnt from people group by age having 1 = 0"), 0)
    assertEquals(likeCount("select age, count(*) as cnt from people group by age having 1 = 1"), groups)
  }

  test("HAVING with a qualified or unqualified group key") {
    val expected = values("select age, count(*) as cnt from people group by age having age > 30 order by age", "age", "cnt")
    assert(expected.nonEmpty && expected.forall(_.head > 30), expected.toString)
    assertEquals(values("select p.age, count(*) as cnt from people p group by p.age having p.age > 30 order by p.age", "age", "cnt"), expected)
    assertEquals(values("select age, count(*) as cnt from people p group by age having age > 30 order by age", "age", "cnt"), expected)
  }

  test("GROUP BY with unqualified keys and aggregate arguments in a join") {
    withR4Orders {
      val expected = List(List(1L, 2L, 30L), List(2L, 1L, 30L), List(3L, 1L, 40L))
      assertEquals(values(s"select pid, count(*) as cnt, sum(total) as s $r4Join group by pid order by pid", "pid", "cnt", "s"), expected)
      assertEquals(values(s"select o.pid, count(*) as cnt, sum(o.total) as s $r4Join group by o.pid order by o.pid", "pid", "cnt", "s"), expected)
    }
  }

  test("GROUP BY keys with the same plain name from different tables stay distinct") {
    withR4Orders {
      assertEquals(
        values(s"select p.age as pa, o.age as oa, count(*) as cnt $r4Join group by p.age, o.age order by p.age", "pa", "oa", "cnt"),
        List(List(24L, 6L, 1L), List(25L, 5L, 2L), List(40L, 6L, 1L))
      )
      assertEquals(rows(s"select count(*) as cnt $r4Join group by p.age, o.age").map(num(_, "cnt")).sorted, List(1L, 1L, 2L))
      val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(s"select p.age, o.age, count(*) $r4Join group by p.age, o.age"))
      assert(e.getMessage.contains("ambiguous column 'age', use an alias"), e.getMessage)
    }
  }

  test("a joined table name is rejected as qualifier once it has an alias, in every clause") {
    List(
      s"select orders.total from people p join orders o on p.id = o.pid",
      s"select o.total from people p join orders o on p.id = o.pid where orders.total > 1",
      s"select o.total from people p join orders o on p.id = o.pid order by orders.total",
      s"select count(*) from people p join orders o on p.id = o.pid group by orders.total",
      "select name from people p where people.age > 1"
    ).foreach {
      sql =>
        val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("unknown table or alias"), s"$sql: ${e.getMessage}")
    }
  }

  test("characterization: with a join p.name and name are two columns with the same label") {
    withR4Orders {
      val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(s"select p.name, name $r4Join"))
      assert(e.getMessage.contains("ambiguous column 'name', use an alias"), e.getMessage)
    }
  }

  // --- fix round 5: DISTINCT, select aliases in ORDER BY / HAVING, comma joins, aggregates ---

  private val r5Items = "t11r5_items"

  // account/discount contain "count"; discount is inserted as 5, 7, 1 (natural order differs from min/max)
  private def withR5Items[T](body: => T): T = {
    val dao = TestDatabase.provider.dao(r5Items)
    dao.drop().result()
    List(("a", 5, 1, 1, 1), ("a", 7, 1, 2, 3), ("b", 1, 2, 3, 3)).foreach {
      case (account, discount, grp, iid, oid) =>
        dao
          .insertOne(
            org.mongodb.scala.bson.collection.immutable.Document("account" -> account, "discount" -> discount, "grp" -> grp, "iid" -> iid, "oid" -> oid)
          )
          .result()
    }
    try body
    finally dao.drop().result()
  }

  private def strings(sql: String, key: String): List[String] = rows(sql).map(_.getString(key))

  test("DISTINCT on an aliased table and a join reads the columns through the resolver") {
    val expected = strings("select name from people where id <= 3 order by name", "name")
    assertEquals(expected.distinct.size, 4)
    assertEquals(strings("select distinct name from people p where p.id <= 3 order by name", "name"), expected)
    assertEquals(strings("select distinct p.name from people p where p.id <= 3 order by p.name desc", "name"), expected.reverse)
    withR4Orders {
      assertEquals(values(s"select distinct pid $r4Join order by pid", "pid"), List(1L, 2L, 3L).map(List(_)))
      assertEquals(values(s"select distinct p.age $r4Join order by p.age", "age"), List(24L, 25L, 40L).map(List(_)))
    }
  }

  // the unaliased form is a characterization (worked before), the aliased form failed with 40235
  test("DISTINCT with GROUP BY returns each selected value once") {
    val ages = values("select age from people group by age order by age", "age")
    assertEquals(values("select distinct age from people group by age, gender order by age", "age"), ages)
    assertEquals(values("select distinct p.age from people p group by p.age, p.gender order by age", "age"), ages)
  }

  test("DISTINCT with GROUP BY and an aggregate: groups by every key, then removes duplicate output rows") {
    val perGroup = values("select age, gender, count(*) as c from people group by age, gender", "age", "c")
    val expected = perGroup.distinct.sortBy(
      r => (r.head, r(1))
    )
    assert(expected.size < perGroup.size, "fixture needs duplicate (age, count) pairs")
    assertEquals(values("select distinct age, count(*) as c from people group by age, gender order by age, c", "age", "c"), expected)
    assertEquals(values("select distinct p.age, count(*) as c from people p group by p.age, p.gender order by p.age, c", "age", "c"), expected)
  }

  test("ORDER BY with DISTINCT needs a selected column") {
    List(
      "select distinct age, count(*) as c from people group by age, gender order by gender",
      "select distinct age from people group by age, gender order by gender",
      "select distinct age from people order by name",
      "select distinct p.age from people p order by p.name"
    ).foreach {
      sql =>
        val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("ORDER BY with DISTINCT needs a selected column"), s"$sql: ${e.getMessage}")
    }
    // selected columns, aliases and aggregates are fine
    val perGroup = values("select age, gender, count(*) as c from people group by age, gender", "age", "c").distinct
    assertEquals(
      values("select distinct age, count(*) as c from people group by age, gender order by c desc, age", "age", "c"),
      perGroup.sortBy(
        r => (-r(1), r.head)
      )
    )
    assertEquals(
      values("select distinct p.age as a from people p order by a desc", "a"),
      values("select age from people group by age order by age desc", "age")
    )
  }

  test("characterization: DISTINCT with count(*) counts per distinct value") {
    val doc = rows("select distinct favoriteFruit, count(*) from people order by count(*) desc").head
    assertEquals(doc.getInteger("count(*)").toInt, 71)
  }

  test("ORDER BY and HAVING use a select alias") {
    assertEquals(strings("select name as n from people order by n", "n"), strings("select name from people order by name", "name"))
    // the alias wins over the source column of the same name
    assertEquals(
      strings("select name as age from people where id <= 4 order by age", "age"),
      strings("select name from people where id <= 4 order by name", "name")
    )
    val grouped = values("select age, count(*) as cnt from people group by age order by age", "age", "cnt")
    val byCount = grouped.sortBy(
      r => (-r(1), r.head)
    )
    assertEquals(values("select age, count(*) as cnt from people group by age order by cnt desc, age", "age", "cnt"), byCount)
    assertEquals(values("select p.age as a, count(*) as cnt from people p group by p.age order by a desc", "a", "cnt"), grouped.reverse)
    assertEquals(values("select age, count(*) as cnt from people group by age having cnt > 10 order by age", "age", "cnt"), grouped.filter(_(1) > 10))
  }

  test("ORDER BY with five keys keeps the key order") {
    val all      = values("select id, age from people", "id", "age")
    val expected = all
      .sortBy(
        r => (-r(1), r.head)
      )
      .map(_.head)
    assertEquals(values("select id, age from people order by age desc, id, name, email, balance", "id").map(_.head), expected)
  }

  test("comma join: reversed operands, several joins, other conditions") {
    withR4Orders {
      withR5Items {
        assertEquals(values(s"select o.oid from people p, $r4Orders o where o.pid = p.id order by o.oid", "oid"), List(1L, 2L, 3L, 4L).map(List(_)))
        assertEquals(
          values(s"select o.oid from people p, $r4Orders o where o.pid = p.id and o.total > 15 order by o.oid", "oid"),
          List(2L, 3L, 4L).map(List(_))
        )
        assertEquals(
          values(s"select p.id, o.oid, i.iid from people p, $r4Orders o, $r5Items i where p.id = o.pid and i.oid = o.oid order by i.iid", "id", "oid", "iid"),
          List(List(1L, 1L, 1L), List(2L, 3L, 2L), List(2L, 3L, 3L))
        )
        // an unqualified column compared with a column is a value comparison, not a join condition (no NullPointerException)
        assertEquals(rows(s"select o.oid from people p, $r4Orders o where p.id = o.pid and pid = oid").size, 0)
      }
    }
  }

  test("comma join: a table name after its alias is rejected") {
    withR4Orders {
      val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(s"select o.oid from people p, $r4Orders o where people.id = o.pid"))
      assert(e.getMessage.contains("unknown table or alias people"), e.getMessage)
    }
  }

  test("count is detected by the function name") {
    withR5Items {
      assertEquals(num(rows(s"select sum(discount) as s from $r5Items").head, "s"), 13L)
      assertEquals(values(s"select grp, sum(discount) as s from $r5Items group by grp order by grp", "grp", "s"), List(List(1L, 12L), List(2L, 1L)))
      assertEquals(strings(s"select distinct account from $r5Items order by account", "account"), List("a", "b"))
    }
  }

  test("max and min without GROUP BY return the maximum and minimum") {
    withR5Items {
      val doc = rows(s"select max(discount) as mx, min(discount) as mn from $r5Items").head
      assertEquals((num(doc, "mx"), num(doc, "mn")), (7L, 1L))
    }
    assertEquals(num(rows("select max(p.age) as m from people p").head, "m"), values("select age from people group by age order by age desc", "age").head.head)
  }

  test("a plain column next to an aggregate without GROUP BY is rejected") {
    List("select name, max(age) from people p", "select p.name, max(p.age) from people p", "select name, count(*) from people").foreach {
      sql =>
        val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("must be in GROUP BY or inside an aggregate function"), s"$sql: ${e.getMessage}")
    }
  }

  test("GROUP BY _id keeps the group key") {
    val result = rows("select _id, count(*) as c from people group by _id")
    assertEquals(result.size, 200)
    assertEquals(result.map(num(_, "c")).distinct, List(1L))
    assertEquals(result.map(_("_id")).distinct.size, 200)
    assert(result.forall(_("_id").isObjectId), result.head.toString)
  }

  test("an aggregate label with a dot is a flat key of the row") {
    val doc = rows("select p.age, sum(p.age) from people p group by p.age order by p.age").head
    assert(doc.keys.toList.contains("sum(p.age)"), doc.toString)
    assertEquals(num(doc, "sum(p.age)"), num(doc, "age") * values("select age, count(*) as c from people group by age order by age", "c").head.head)
  }

  // --- final-review fix wave: DISTINCT inside aggregates, aggregates only in HAVING / ORDER BY, case, count(column) ---

  private val r6Items = "t11r6_items"

  // account: a, a, b, a, null, missing; discount 5, 7, 1, 5, 5, 7; grp 1, 1, 2, 2, 2, 2
  private def withR6Items[T](body: => T): T = {
    val dao = TestDatabase.provider.dao(r6Items)
    dao.drop().result()
    List[(Option[Option[String]], Int, Int)](
      (Some(Some("a")), 5, 1),
      (Some(Some("a")), 7, 1),
      (Some(Some("b")), 1, 2),
      (Some(Some("a")), 5, 2),
      (Some(None), 5, 2),
      (None, 7, 2)
    ).foreach {
      case (account, discount, grp) =>
        val base = org.mongodb.scala.bson.collection.immutable.Document("discount" -> discount, "grp" -> grp)
        val doc  = account match {
          case Some(Some(a)) => base + ("account" -> a)
          case Some(None)    => base + ("account" -> org.mongodb.scala.bson.BsonNull())
          case None          => base
        }
        dao.insertOne(doc).result()
    }
    try body
    finally dao.drop().result()
  }

  test("DISTINCT inside count, sum and avg uses the distinct non-NULL values") {
    withR6Items {
      val doc = rows(
        s"select count(distinct account) as ca, count(account) as cn, count(*) as c, count(1) as c1, sum(distinct discount) as sd, sum(discount) as s, min(distinct discount) as mn, max(distinct discount) as mx, avg(distinct discount) as ad from $r6Items"
      ).head
      assertEquals(List("ca", "cn", "c", "c1", "sd", "s", "mn", "mx").map(num(doc, _)), List(2L, 4L, 6L, 6L, 13L, 30L, 1L, 7L))
      assertEqualsDouble(doc("ad").asNumber().doubleValue(), 13.0 / 3, 0.0001)
    }
  }

  test("DISTINCT inside aggregates with GROUP BY, an alias, HAVING and ORDER BY") {
    withR6Items {
      assertEquals(
        values(
          s"select i.grp, count(distinct i.account) as ca, sum(distinct i.discount) as sd, count(i.account) as cn from $r6Items i group by i.grp order by count(distinct i.account) desc",
          "grp",
          "ca",
          "sd",
          "cn"
        ),
        List(List(2L, 2L, 13L, 2L), List(1L, 1L, 12L, 2L))
      )
      assertEquals(values(s"select grp from $r6Items group by grp having count(distinct account) > 1", "grp"), List(List(2L)))
    }
    withR4Orders {
      assertEquals(num(rows(s"select count(distinct p.id) as c $r4Join").head, "c"), 3L)
    }
  }

  test("an aggregate only in HAVING or ORDER BY is computed") {
    val perAge = values("select age, count(*) as c from people group by age order by age", "age", "c")
    assertEquals(values("select age from people group by age having count(*) > 10 order by age", "age"), perAge.filter(_(1) > 10).map(_.take(1)))
    assertEquals(
      values("select age from people group by age order by count(*) desc, age", "age"),
      perAge
        .sortBy(
          r => (-r(1), r.head)
        )
        .map(_.take(1))
    )
  }

  test("aggregates in ORDER BY and HAVING are matched case-insensitively") {
    val perAge = values("select age, count(*) as c, sum(age) as s from people group by age order by age", "age", "c", "s")
    assertEquals(
      values("select age, sum(age) from people group by age order by SUM(age) desc", "age"),
      perAge
        .sortBy(
          r => -r(2)
        )
        .map(_.take(1))
    )
    assertEquals(values("select age, count(*) from people group by age having COUNT(*) > 10 order by age", "age"), perAge.filter(_(1) > 10).map(_.take(1)))
  }

  test("an aggregate argument that is not a column is rejected") {
    List("select sum(age * 2) from people", "select age, avg(age + 1) from people group by age", "select sum(1) from people").foreach {
      sql =>
        val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("needs a column as argument"), s"$sql: ${e.getMessage}")
    }
  }

  test("characterization: ON with reversed operands and nested paths keep working") {
    withR4Orders {
      assertEquals(values(s"select o.oid from people p join $r4Orders o on o.pid = p.id order by o.oid", "oid"), List(1L, 2L, 3L, 4L).map(List(_)))
    }
  }

  private def pipelineOf(sql: String): List[org.mongodb.scala.Document] = MongoSqlQueryHolder(sql).getAggregatePipeline

  test("the pipeline has a $facet only for HAVING without GROUP BY") {
    def hasFacet(sql: String): Boolean = pipelineOf(sql).exists(_.keys.exists(_ == "$facet"))
    assert(hasFacet("select count(*) as cnt from people having count(*) > 1"))
    assert(!hasFacet("select count(*) as cnt from people"))
    assert(!hasFacet("select age, count(*) as cnt from people group by age having count(*) > 1"))
    assert(!hasFacet("select distinct age from people"))
  }

  test("a plain column that is no group key is rejected in ORDER BY and HAVING of a grouped query") {
    List("select age, count(*) as cnt from people group by age order by name", "select age, count(*) as cnt from people group by age having name = 'x'")
      .foreach {
        sql => intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
      }
  }

  test("the whole ORDER BY of an aggregate query without GROUP BY and DISTINCT is ignored") {
    List(
      "select count(*) as cnt from people order by id, cnt",
      "select count(*) as cnt from people order by age + 1",
      "select count(*) as cnt from people order by lower(name)"
    ).foreach {
      sql =>
        assertEquals(rows(sql).size, 1, sql)
        assert(!pipelineOf(sql).exists(_.keys.exists(_ == "$sort")), sql)
    }
  }

  test("HAVING with ORDER BY on an aggregate query without GROUP BY runs") {
    val sql = "select count(*) as c from people having count(*) > 0 order by id"
    assertEquals(rows(sql).size, 1)
    assert(!pipelineOf(sql).exists(_.keys.exists(_ == "$sort")), sql)
    assert(pipelineOf(sql).exists(_.keys.exists(_ == "$facet")), sql)
  }

  test("ORDER BY a plain column of a DISTINCT aggregate query is rejected") {
    intercept[IllegalArgumentException](MongoSqlQueryHolder("select distinct count(*) as c from people order by name"))
  }

  test("a non-aggregate function in HAVING of an aggregate query without GROUP BY is rejected") {
    intercept[IllegalArgumentException](MongoSqlQueryHolder("select count(*) from people having lower(name) = 'x'"))
  }

  test("a plain column that is no group key is rejected in HAVING of an aggregate query without GROUP BY") {
    List("select count(*) from people having name = 'x'", "select distinct age from people having name = 'x'").foreach {
      sql => intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
    }
  }

  test("a table name in quotes is a qualifier of the select list and WHERE") {
    val rows = MongoSqlQueryHolder("select people.name from \"people\" where people.name = 'Massey Sears'").run(TestDatabase.provider).resultList()
    assertEquals(rows.size, 1)
    assertEquals(rows.head.getString("name"), "Massey Sears")
  }

  test("a quoted qualifier and quoted columns are resolved") {
    assertEquals(rows("select \"people\".name from \"people\" where id = 1").head.getString("name"), "Bowen Leon")
    assertEquals(rows("select \"people\".\"name\" from people where \"id\" = 1").head.getString("name"), "Bowen Leon")
    assertEquals(rows("select * from people where \"id\" = 1").size, 1)
    assertEquals(rows("select \"people\".* from \"people\" where id = 1").head.keys.toList.sorted, personFields.sorted)
  }

  test("a doubled quote in a quoted column is one quote") {
    val dao = TestDatabase.provider.dao("select_doubled_quote")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("x\"y" -> 1L)).result()
    try {
      val result = rows("select \"x\"\"y\" from select_doubled_quote where \"x\"\"y\" = 1")
      assertEquals(result.size, 1)
      assertEquals(result.head.getLong("x\"y").toLong, 1L)
    }
    finally dao.drop().result()
  }

  test("a quoted alias is the alias") {
    assertEquals(rows("select a.name from people \"a\" where a.id = 1").head.getString("name"), "Bowen Leon")
  }

  test("a quoted table in a join is a qualifier and a collection") {
    withOrders {
      assertEquals(
        rows("select \"people\".name from \"people\" join t11_orders o on \"people\".id = o.pid where \"people\".id = 1").head.getString("name"),
        "Bowen Leon"
      )
      assertEquals(rows("select p.name from people p join \"t11_orders\" o on p.id = o.pid where p.id = 1").head.getString("name"), "Bowen Leon")
    }
  }

  private def withDoubledQuoteCollection[T](body: => T): T = {
    val dao = TestDatabase.provider.dao("select_doubled_quote")
    dao.drop().result()
    dao
      .insertMany(
        List(
          org.mongodb.scala.bson.collection.immutable.Document("x\"y" -> 1L, "name" -> "n1", "a" -> 1L),
          org.mongodb.scala.bson.collection.immutable.Document("x\"y" -> 1L, "name" -> "n2", "a" -> 2L)
        )
      )
      .result()
    try body
    finally dao.drop().result()
  }

  test("a quoted alias with a doubled quote is the qualifier") {
    withDoubledQuoteCollection {
      val result = rows("select \"q\"\"r\".a from select_doubled_quote \"q\"\"r\" where \"q\"\"r\".a = 1")
      assertEquals(result.size, 1)
      assertEquals(result.head.getLong("a").toLong, 1L)
    }
  }

  test("a join alias with a doubled quote is the qualifier") {
    withOrders {
      val result = rows("select \"j\"\"k\".note from people p join t11_orders \"j\"\"k\" on p.id = \"j\"\"k\".pid where p.id = 1")
      assertEquals(result.size, 1)
      assertEquals(result.head.getString("note"), "first")
    }
  }

  test("a join on a quoted collection with a doubled quote finds the rows") {
    val dao = TestDatabase.provider.dao("j\"k")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("pid" -> 1, "note" -> "quoted")).result()
    try {
      val result = rows("select p.name, \"j\"\"k\".note from people p join \"j\"\"k\" on p.id = \"j\"\"k\".pid where p.id = 1")
      assertEquals(result.size, 1)
      assertEquals(result.head.getString("note"), "quoted")
    }
    finally dao.drop().result()
  }

  test("the label of a quoted column is the unquoted name with an alias and with GROUP BY") {
    withDoubledQuoteCollection {
      val aliased = rows("select \"x\"\"y\", \"name\" from select_doubled_quote a where a.a = 1")
      assertEquals(aliased.head.keys.toList.sorted, List("name", "x\"y"))
      assertEquals(aliased.head.getString("name"), "n1")
      val grouped = rows("select \"x\"\"y\", count(*) as c from select_doubled_quote group by \"x\"\"y\"")
      assertEquals(grouped.size, 1)
      assert(grouped.head.keys.toList.contains("x\"y"), grouped.head.keys.toString)
      assertEquals(grouped.head.getLong("x\"y").toLong, 1L)
      val groupedAlias = rows("select \"x\"\"y\", count(*) as c from select_doubled_quote a group by \"x\"\"y\"")
      assert(groupedAlias.head.keys.toList.contains("x\"y"), groupedAlias.head.keys.toString)
    }
  }

  test("a quoted AS label is the unquoted label") {
    withDoubledQuoteCollection {
      val result = rows("select name as \"n\"\"m\" from select_doubled_quote where a = 1")
      assertEquals(result.head.getString("n\"m"), "n1")
    }
  }

  test("a double-quoted value on the right side is the unquoted text") {
    withDoubledQuoteCollection {
      assertEquals(rows("select * from select_doubled_quote where name = \"n1\"").size, 1)
      val dao = TestDatabase.provider.dao("select_doubled_quote")
      dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("name" -> "x\"y")).result()
      assertEquals(rows("select * from select_doubled_quote where name = \"x\"\"y\"").size, 1)
    }
  }

  test("a double-quoted value is compared as text, not converted to a number") {
    val dao = TestDatabase.provider.dao("select_quoted_value")
    dao.drop().result()
    dao
      .insertMany(
        List(org.mongodb.scala.bson.collection.immutable.Document("code" -> "123"), org.mongodb.scala.bson.collection.immutable.Document("code" -> 123L))
      )
      .result()
    try {
      val quoted = rows("select * from select_quoted_value where code = \"123\"")
      assertEquals(quoted.size, 1)
      assert(quoted.head.toBsonDocument.get("code").isString)
      val bare = rows("select * from select_quoted_value where code = 123")
      assertEquals(bare.size, 1)
      assert(bare.head.toBsonDocument.get("code").isInt64)
    }
    finally dao.drop().result()
  }

  test("a dot inside a quoted table name separates database and collection") {
    assertEquals(MongoSqlQueryHolder("SELECT * FROM \"db.t\"").getCollection, "db:t")
    assertEquals(MongoSqlQueryHolder("SELECT * FROM `db.t`").getCollection, "db:t")
    assertEquals(MongoSqlQueryHolder("SELECT * FROM db.t").getCollection, "db:t")
  }

  test("the table name and the schema-qualified table name are qualifiers of an unaliased base table") {
    val expected = rows("select name from people where id = 1").head.getString("name")
    assertEquals(rows("select people.name from `mongocamp-unit-test`.people where id = 1").head.getString("name"), expected)
    assertEquals(rows("select `mongocamp-unit-test`.people.name from `mongocamp-unit-test`.people where id = 1").head.getString("name"), expected)
    assertEquals(rows("select name from `mongocamp-unit-test`.people where `mongocamp-unit-test`.people.id = 1").size, 1)
    assertEquals(rows("select name from `mongocamp-unit-test`.people where people.id = 1").size, 1)
  }

  test("the schema-qualified table name is a qualifier in a JOIN ON") {
    withOrders {
      val result = rows(
        "select people.name, o.total from `mongocamp-unit-test`.people join t11_orders o on `mongocamp-unit-test`.people.id = o.pid where `mongocamp-unit-test`.people.id = 1"
      )
      assertEquals(result.size, 1)
      assertEquals(result.head.getString("name"), rows("select name from people where id = 1").head.getString("name"))
    }
  }

  test("an output label starting with a dollar sign is rejected") {
    val error = intercept[InvalidStatementException](MongoSqlQueryHolder("select name as \"$x\" from people"))
    assert(error.getMessage.contains("an output label must not start with $"), error.getMessage)
  }

  test("ORDER BY and HAVING find a quoted alias") {
    withDoubledQuoteCollection {
      val ordered = rows("select name as \"n\"\"m\" from select_doubled_quote order by \"n\"\"m\" desc")
      assertEquals(ordered.map(_.getString("n\"m")), List("n2", "n1"))
      assertEquals(rows("select name, count(*) as \"c\"\"d\" from select_doubled_quote group by name having \"c\"\"d\" >= 1").size, 2)
      assertEquals(rows("select name, count(*) as \"c\"\"d\" from select_doubled_quote group by name having \"c\"\"d\" > 1").size, 0)
    }
  }

  // --- functions and arithmetic in the select list ---

  // the value of one expression for the person with this id (id 0 has a stringNumber, id 1 has none)
  private def calc(expression: String, id: Int = 0): org.bson.BsonValue = {
    val result = rows(s"select $expression as r from people where id = $id")
    assertEquals(result.size, 1, expression)
    result.head("r")
  }

  private def calcText(expression: String, id: Int = 0): String = calc(expression, id).asString().getValue

  private def calcLong(expression: String, id: Int = 0): Long = calc(expression, id).asNumber().longValue()

  // the keys of the first row without the _id that a projection keeps
  private def labels(sql: String): List[String] = rows(sql).head.keys.toList.filterNot(_ == "_id")

  private def calcDouble(expression: String, id: Int = 0): Double = calc(expression, id).asNumber().doubleValue()

  test("select list: CONCAT and || of columns, literals and numbers") {
    assertEquals(calcText("concat(name, ' <', email, '>')"), "Cheryl Hoffman <cherylhoffman@melbacor.com>")
    assertEquals(calcText("name || '-' || gender"), "Cheryl Hoffman-female")
    assertEquals(calcText("concat(name, age)"), "Cheryl Hoffman25")
    assertEquals(calcText("concat('a', 1, 2.5)"), "a12.5")
    // a literal that starts with a dollar sign stays text
    assertEquals(calcText("concat('$name', name)"), "$nameCheryl Hoffman")
  }

  test("select list: CONCAT converts double literals and constant arithmetic like the server") {
    assertEquals(calcText("concat('a', 0.0005)"), "a0.0005")
    assertEquals(calcText("concat('a', 12345678.5)"), "a12345678.5")
    assertEquals(calcText("concat('a', 1 + 2)"), "a3")
  }

  test("select list: CONCAT with a NULL or missing argument is NULL") {
    assert(calc("concat(name, stringNumber)", 1).isNull)
    assert(calc("name || stringNumber", 1).isNull)
    assert(calc("concat(name, null)").isNull)
    assertEquals(calcText("concat(name, stringNumber)"), "Cheryl Hoffman123")
  }

  test("select list: LOWER and UPPER") {
    assertEquals(calcText("lower(name)"), "cheryl hoffman")
    assertEquals(calcText("upper(gender)"), "FEMALE")
    assertEquals(calcText("upper(stringNumber)"), "123")
    // NULL in, NULL out (MongoDB would return an empty string)
    assert(calc("lower(stringNumber)", 1).isNull)
    assert(calc("upper(stringNumber)", 1).isNull)
  }

  test("select list: LENGTH and CHAR_LENGTH count characters and are NULL for NULL") {
    assertEquals(calcLong("length(name)"), 14L)
    assertEquals(calcLong("char_length(gender)"), 6L)
    assertEquals(calcLong("length(age)"), 2L)
    assert(calc("length(stringNumber)", 1).isNull)
    assert(calc("char_length(stringNumber)", 1).isNull)
  }

  test("select list: SUBSTRING is 1-based, with and without length") {
    assertEquals(calcText("substring(name, 1, 6)"), "Cheryl")
    assertEquals(calcText("substring(name, 8)"), "Hoffman")
    assertEquals(calcText("substring(name from 8 for 3)"), "Hof")
    assertEquals(calcText("substring(name from 8)"), "Hoffman")
    assertEquals(calcText("substring(name, 100)"), "")
    assertEquals(calcText("substring(name, 1 + 7, 1 + 2)"), "Hof")
    // standard SQL: the positions start .. start + length - 1, a start below 1 cuts the length
    assertEquals(calcText("substring(name, 0, 3)"), "Ch")
    assertEquals(calcText("substring(name, -1, 3)"), "C")
    assertEquals(calcText("substring(name, -5, 2)"), "")
    assertEquals(calcText("substring(name, 0)"), "Cheryl Hoffman")
    assert(calc("substring(stringNumber, 1)", 1).isNull)
    assert(calc("substring(stringNumber, 1, 2)", 1).isNull)
  }

  test("select list: TRIM, LTRIM and RTRIM") {
    assertEquals(calcText("trim('  ab  ')"), "ab")
    assertEquals(calcText("ltrim('  ab  ')"), "ab  ")
    assertEquals(calcText("rtrim('  ab  ')"), "  ab")
    assertEquals(calcText("trim(both 'x' from 'xxaxx')"), "a")
    assertEquals(calcText("trim(leading 'x' from 'xxaxx')"), "axx")
    assertEquals(calcText("trim(trailing 'x' from 'xxaxx')"), "xxa")
    assertEquals(calcText("trim(name)"), "Cheryl Hoffman")
    assert(calc("trim(stringNumber)", 1).isNull)
  }

  test("select list: COALESCE and IFNULL take the first value that is not NULL") {
    assertEquals(calcText("coalesce(stringNumber, 'none')"), "123")
    assertEquals(calcText("coalesce(stringNumber, 'none')", 1), "none")
    assertEquals(calcText("coalesce(stringNumber, noSuchField, 'last')", 1), "last")
    assertEquals(calcText("coalesce(noSuchField, stringNumber, name)", 1), "Bowen Leon")
    assertEquals(calcText("ifnull(stringNumber, 'n/a')", 1), "n/a")
    assertEquals(calcText("ifnull(stringNumber, 'n/a')"), "123")
    assert(calc("coalesce(stringNumber, noSuchField)", 1).isNull)
    assertEquals(calcText("coalesce(name)"), "Cheryl Hoffman")
  }

  test("select list: ABS and ROUND") {
    assertEquals(calcLong("abs(age - 100)"), 75L)
    assertEquals(calcLong("abs(-age)"), 25L)
    assertEquals(calcDouble("round(balance / 7, 2)"), 478.43)
    assertEquals(calcLong("round(balance, -2)"), 3300L)
    assertEquals(calcLong("round(age)"), 25L)
    // MongoDB rounds half to even
    assertEquals(calcDouble("round(2.5)"), 2.0)
    assertEquals(calcDouble("round(3.5)"), 4.0)
    assert(calc("abs(noSuchField)").isNull)
    assert(calc("round(noSuchField, 1)").isNull)
  }

  test("select list: arithmetic with precedence, parentheses and unary minus") {
    assertEquals(calcLong("age + 1"), 26L)
    assertEquals(calcLong("age + 2 * 3"), 31L)
    assertEquals(calcLong("(age + 2) * 3"), 81L)
    assertEquals(calcLong("age - 5 - 5"), 15L)
    assertEquals(calcLong("-age + 10"), -15L)
    assertEquals(calcLong("- 5 + age"), 20L)
    assertEquals(calcLong("-(age + 5)"), -30L)
    assertEquals(calcDouble("balance - age"), 3324.0)
    assertEquals(calcDouble("age * 1.5"), 37.5)
    assert(calc("age + noSuchField").isNull)
  }

  test("select list: the division always gives a double") {
    assert(calc("age / 5").isDouble)
    assertEquals(calcDouble("age / 5"), 5.0)
    assertEquals(calcDouble("age / 2"), 12.5)
    assertEquals(calcDouble("(age + 5) / (1 + 1)"), 15.0)
  }

  test("select list: text in arithmetic is rejected") {
    val e = intercept[InvalidStatementException](MongoSqlQueryHolder("select 'a' + 1 from people"))
    assert(e.getMessage.contains("needs numbers"), e.getMessage)
  }

  test("select list: functions inside functions") {
    assertEquals(calcText("lower(concat(name, '-', gender))"), "cheryl hoffman-female")
    assertEquals(calcText("upper(substring(name, 1, 3))"), "CHE")
    assertEquals(calcLong("length(lower(name))"), 14L)
    assertEquals(calcText("coalesce(lower(stringNumber), upper(gender))", 1), "MALE")
    assertEquals(calcDouble("round(abs(age - 100) / 7, 1)"), 10.7)
    assertEquals(calcText("concat(upper(name), ':', length(name) * 2)"), "CHERYL HOFFMAN:28")
    assert(calc("lower(upper(stringNumber))", 1).isNull)
  }

  test("select list: the label is the alias or the text of the expression") {
    assertEquals(labels("select lower(name) from people where id = 0"), List("lower(name)"))
    assertEquals(labels("select lower(name) as n from people where id = 0"), List("n"))
    assertEquals(labels("select name || '!' from people where id = 0"), List("name || '!'"))
    assertEquals(labels("select (age + 1) * 2 from people where id = 0"), List("(age + 1) * 2"))
    assertEquals(MongoSqlQueryHolder("select lower(name), upper(name) as u, age + 1 from people").getSelectColumns, List("lower(name)", "u", "age + 1"))
    assertEquals(MongoSqlQueryHolder("select lower(name) as n from people").getKeysFromSelect, List("n"))
  }

  test("select list: a label with a dot is a flat field, not a nested document") {
    val qualified = rows("select lower(p.name) from people p where p.id = 0").head
    assertEquals(qualified.keys.toList.filterNot(_ == "_id"), List("lower(p.name)"))
    assertEquals(qualified.getString("lower(p.name)"), "cheryl hoffman")
    val number = rows("select age * 1.5 from people where id = 0").head
    assertEquals(number.keys.toList.filterNot(_ == "_id"), List("age * 1.5"))
    val aliased = rows("select lower(name) as \"a.b\" from people where id = 0").head
    assertEquals(aliased.keys.toList.filterNot(_ == "_id"), List("a.b"))
    assertEquals(aliased.getString("a.b"), "cheryl hoffman")
  }

  test("select list: the same expression with two labels, next to plain columns") {
    val doc = rows("select name, lower(name) as a, lower(name) as b, age + 1 as next from people where id = 0").head
    assertEquals(doc.keys.toList.filterNot(_ == "_id").sorted, List("a", "b", "name", "next"))
    assertEquals(doc.getString("a"), "cheryl hoffman")
    assertEquals(doc.getString("b"), "cheryl hoffman")
    assertEquals(doc.getString("name"), "Cheryl Hoffman")
    // an alias that is the name of a source column does not change the other expressions
    val shadow = rows("select upper(name) as name, lower(name) as l from people where id = 0").head
    assertEquals(shadow.getString("name"), "CHERYL HOFFMAN")
    assertEquals(shadow.getString("l"), "cheryl hoffman")
  }

  test("select list: columns with a table qualifier or alias inside a function") {
    val aliased = rows("select lower(p.name) as n, upper(p.gender) || '!' as g, p.age + 1 as a from people p where p.id = 0").head
    assertEquals(aliased.getString("n"), "cheryl hoffman")
    assertEquals(aliased.getString("g"), "FEMALE!")
    assertEquals(num(aliased, "a"), 26L)
    assertEquals(rows("select lower(people.name) as n from people where people.id = 0").head.getString("n"), "cheryl hoffman")
    assertEquals(rows("select lower(\"p\".\"name\") as n from people \"p\" where p.id = 0").head.getString("n"), "cheryl hoffman")
  }

  test("select list: ORDER BY the alias of a function or arithmetic expression") {
    val upper = rows("select upper(name) as u from people order by u").map(_.getString("u"))
    assertEquals(upper.size, 200)
    assertEquals(upper, upper.sorted)
    assertEquals(upper.head, "ADELE MELTON")
    val longest = rows("select name, length(name) as len from people order by len desc, name limit 3")
    assertEquals(longest.map(num(_, "len")), longest.map(num(_, "len")).sorted.reverse)
    assertEquals(num(rows("select age * -1 as neg from people order by neg limit 1").head, "neg"), num(rows("select max(age) as m from people").head, "m") * -1)
  }

  test("select list: a function does not group the rows and does not make an aggregate query") {
    assert(MongoSqlQueryHolder("select lower(name) from people").hasFunctionCallInSelect)
    assert(!MongoSqlQueryHolder("select lower(name) from people").hasAggregateInSelect)
    assert(!MongoSqlQueryHolder("select age + 1 from people").hasFunctionCallInSelect)
    assert(MongoSqlQueryHolder("select round(avg(age)) from people").hasFunctionCallInSelect)
    assert(MongoSqlQueryHolder("select round(avg(age)) from people").hasAggregateInSelect)
    assertEquals(rows("select lower(name) as n from people").size, 200)
  }

  test("select list: a function with LIMIT and WHERE") {
    val result = rows("select lower(name) as n from people where age > 30 and gender = 'male' order by name limit 5")
    assertEquals(result.size, 5)
    assert(
      result.forall(
        r => r.getString("n") == r.getString("n").toLowerCase
      )
    )
  }

  test("select list: functions of a GROUP BY column and of aggregates") {
    assertEquals(
      rows("select lower(gender) as g, count(*) as c from people group by gender order by g").map(
        r => (r.getString("g"), num(r, "c"))
      ),
      List(("female", 98L), ("male", 102L))
    )
    assertEquals(rows("select round(avg(age), 1) as a from people group by gender order by gender").map(_.getDouble("a").toDouble), List(29.3, 30.3))
    assertEquals(rows("select upper(gender) || '/' || favoriteFruit as k from people group by gender, favoriteFruit").size, 6)
    assert(rows("select upper(gender) || '/' || favoriteFruit as k from people group by gender, favoriteFruit").map(_.getString("k")).contains("MALE/apple"))
    assertEquals(rows("select lower(p.gender) as g, count(*) as c from people p group by p.gender order by c desc").head.getString("g"), "male")
    assertEquals(labels("select lower(gender) from people group by gender order by gender"), List("lower(gender)"))
    assertEquals(rows("select lower(gender) as g, count(*) as c from people group by gender having g = 'male'").map(_.getString("g")), List("male"))
    assertEquals(rows("select lower(gender) as g, count(*) * 2 as c2 from people group by gender order by g").map(num(_, "c2")), List(196L, 204L))
  }

  test("select list: a function of an aggregate query without GROUP BY") {
    assertEquals(rows("select round(avg(age)) as a from people").head.getDouble("a").toDouble, 30.0)
    assertEquals(num(rows("select count(*) * 2 as c from people").head, "c"), 400L)
    val range = rows("select max(age) - min(age) as span, max(age) as hi, min(age) as lo from people").head
    assertEquals(num(range, "span"), num(range, "hi") - num(range, "lo"))
    assertEquals(rows("select upper('x') || count(*) as c from people").head.getString("c"), "X200")
    assertEquals(
      rows("select round(sum(balance) / count(*), 2) as avgBalance from people").head.getDouble("avgBalance").toDouble,
      rows("select round(avg(balance), 2) as a from people").head.getDouble("a").toDouble
    )
  }

  test("select list: a column that is not in GROUP BY is rejected in a function") {
    List(
      "select lower(name), count(*) from people group by gender",
      "select lower(name), count(*) from people",
      "select age + 1 from people group by gender",
      "select round(avg(age) + age) from people group by gender"
    ).foreach {
      sql =>
        val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("which is not in GROUP BY"), s"$sql: ${e.getMessage}")
    }
  }

  test("select list: a function that is not in the supported set is rejected with its name") {
    List("select foo(name) from people", "select foo(gender), count(*) from people group by gender", "select lower(foo(name)) from people").foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("function foo is not supported in the select list"), s"$sql: ${e.getMessage}")
    }
    val arity = intercept[InvalidStatementException](MongoSqlQueryHolder("select lower(name, 'x') from people"))
    assert(arity.getMessage.contains("function lower needs 1 argument"), arity.getMessage)
  }

  test("select list: DISTINCT with a function is rejected") {
    val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("select distinct lower(gender) from people"))
    assert(e.getMessage.contains("DISTINCT is not supported with functions or arithmetic"), e.getMessage)
  }

  test("select list: a function in HAVING that is not selected keeps its rejection") {
    val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("select gender, count(*) as c from people group by gender having lower(gender) = 'male'"))
    assert(e.getMessage.contains("not an aggregate function"), e.getMessage)
  }

  test("select list: HAVING on an unaliased selected computed expression") {
    assertEquals(rows("select lower(gender), count(*) as c from people group by gender having lower(gender) = 'male'").size, 1)
  }

  test("select list: an expression over aggregates of an empty collection is one row, computed on the empty aggregate") {
    TestDatabase.provider.dao("select_empty_calc").drop().result()
    assertEquals(num(rows("select coalesce(max(age), 0) as m from select_empty_calc").head, "m"), 0L)
    assertEquals(num(rows("select count(*) * 2 as c from select_empty_calc").head, "c"), 0L)
    assertEquals(rows("select concat('n=', count(*)) as c from select_empty_calc").head.getString("c"), "n=0")
    assert(rows("select round(avg(age), 1) as a from select_empty_calc").head("a").isNull)
    assertEquals(rows("select lower(gender) as g, count(*) as c from select_empty_calc group by gender").size, 0)
  }

  test("select list: literals, modulo and unsupported items of a non-grouped select list") {
    assertEquals(calcLong("1"), 1L)
    assertEquals(calcText("'x'"), "x")
    assert(calc("null").isNull)
    assertEquals(calcLong("age % 7"), 4L)
    assertEquals(rows("select 'x' as k from people").size, 200)
    List(
      "select cast(age as varchar) from people"                -> "CAST",
      "select case when age > 1 then 1 else 2 end from people" -> "CASE",
      "select row_number() over (order by age) from people"    -> "window function"
    ).foreach {
      case (sql, construct) =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains(construct) && e.getMessage.contains("not supported in the select list"), s"$sql: ${e.getMessage}")
    }
  }

  test("select list: ORDER BY a function or arithmetic expression that is not selected") {
    val byLower = rows("select name from people order by lower(name)").map(_.getString("name"))
    assertEquals(byLower, byLower.sortBy(_.toLowerCase))
    assert(!rows("select name from people order by lower(name)").head.keys.toList.exists(_.startsWith("_mongocamp")))
    assertEquals(
      rows("select name, age from people order by -age, name").map(num(_, "age")).head,
      rows("select max(age) as m from people").map(num(_, "m")).head
    )
    assertEquals(
      rows("select age from people order by age + 1 limit 1").map(num(_, "age")),
      List(rows("select min(age) as m from people").map(num(_, "m")).head)
    )
    // the same expression, selected with other case, is one computed field
    assertEquals(rows("select LOWER(name) as n from people order by lower(name)").map(_.getString("n")), byLower.map(_.toLowerCase).sorted)
    assertEquals(rows("select gender, count(*) as c from people group by gender order by lower(gender)").map(_.getString("gender")), List("female", "male"))
    val star = rows("select * from people order by lower(name) limit 2")
    assert(
      star.forall(
        d => !d.keys.toList.exists(_.startsWith("_mongocamp"))
      )
    )
    List(
      "select name from people order by case when age > 1 then 1 else 2 end",
      "select name, count(*) from people group by name order by cast(name as varchar)"
    ).foreach {
      sql => intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
    }
    val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("select gender, count(*) from people group by gender order by lower(name)"))
    assert(e.getMessage.contains("which is not in GROUP BY"), e.getMessage)
  }

  test("select list: a computed item with ORDER BY a plain column and LIMIT") {
    val plain    = rows("select name, age from people order by age desc, name limit 5 offset 2").map(_.getString("name"))
    val computed = rows("select name, age + 1 as next, lower(name) as l from people order by age desc, name limit 5 offset 2")
    assertEquals(computed.map(_.getString("name")), plain)
    assertEquals(
      computed.map(num(_, "next")),
      computed
        .map(
          d => num(d, "next")
        )
        .sorted
        .reverse
    )
    assertEquals(
      computed.map(
        d => d.getString("l")
      ),
      plain.map(_.toLowerCase)
    )
  }

  test("select list: a function in WHERE is rejected") {
    List("select name from people where lower(name) = 'x'", "select name from people where length(name) > 3", "select name from people where trim(name) = 'x'")
      .foreach {
        sql =>
          val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
          assert(e.getMessage.contains("functions in WHERE are not supported"), e.getMessage)
      }
    assertEquals(rows("select name from people where name = concat('Cheryl', ' ', 'Hoffman')").size, 1)
    assertEquals(rows("select name from people where name like 'Cheryl%' and age in (25, 26)").size, 1)
  }

  test("select list: SUBSTRING with a negative literal length is rejected, a computed one is empty") {
    val e = intercept[InvalidStatementException](MongoSqlQueryHolder("select substring(name, 1, -2) from people"))
    assert(e.getMessage.contains("length that is not negative"), e.getMessage)
    assertEquals(calcText("substring(name, 1, age - 30)"), "")
  }

  test("select list: GROUP BY a function is rejected") {
    val e = intercept[InvalidStatementException](MongoSqlQueryHolder("select lower(city), count(*) from people group by lower(city)"))
    assert(e.getMessage.contains("expressions in GROUP BY are not supported"), e.getMessage)
  }

  test("select list: DISTINCT with a parenthesized function is rejected, a parenthesized item has the label of its expression") {
    intercept[IllegalArgumentException](MongoSqlQueryHolder("select distinct (lower(gender)) from people"))
    assertEquals(MongoSqlQueryHolder("select (age + 1) from people").getKeysFromSelect, List("age + 1"))
    assertEquals(MongoSqlQueryHolder("select (age + 1) from people").getSelectColumns, List("age + 1"))
  }

  test("select list: labels of TRIM and SUBSTRING FROM FOR are the text of the parser") {
    assertEquals(labels("select trim(name) from people where id = 0"), List("Trim( name )"))
    assertEquals(labels("select trim(both 'x' from name) from people where id = 0"), List("Trim( BOTH 'x' FROM name )"))
    assertEquals(labels("select substring(name from 2 for 3) from people where id = 0"), List("substring(name from 2 for 3)"))
  }

  test("select list: * next to a function is rejected") {
    intercept[IllegalArgumentException](MongoSqlQueryHolder("select *, lower(name) from people"))
    intercept[IllegalArgumentException](MongoSqlQueryHolder("select p.*, lower(p.name) from people p"))
  }

  test("select list: functions over the columns of a join") {
    withOrders {
      val explicit = rows("select lower(p.name) as n, o.total * 2 as t from people p join t11_orders o on p.id = o.pid where p.id = 1").head
      assertEquals(explicit.getString("n"), "bowen leon")
      assertEquals(num(explicit, "t"), 20L)
      val comma = rows("select upper(o.note) as n from people p, t11_orders o where p.id = o.pid").head
      assertEquals(comma.getString("n"), "FIRST")
      // an unqualified column of a join is read from the merged row
      assertEquals(rows("select upper(note) as n from people p join t11_orders o on p.id = o.pid").head.getString("n"), "FIRST")
    }
  }

  test("select list: Unicode code points count as one character in LENGTH and SUBSTRING") {
    assertEquals(calcLong("length('a\uD83D\uDE00b')"), 3L)
    assertEquals(calcText("substring('a\uD83D\uDE00b', 2, 1)"), "\uD83D\uDE00")
  }

  test("select list: a division by zero raises an exception") {
    // the server error (MongoCommandException, possibly wrapped) names the division by zero
    val error    = intercept[Exception](rows("select age / 0 as r from people"))
    val messages = Iterator.iterate[Throwable](error)(_.getCause).takeWhile(_ != null).map(_.getMessage).mkString(" | ")
    assert(messages.toLowerCase.contains("by zero"), messages)
    val modulo         = intercept[Exception](rows("select age % 0 as r from people"))
    val moduloMessages = Iterator.iterate[Throwable](modulo)(_.getCause).takeWhile(_ != null).map(_.getMessage).mkString(" | ")
    assert(moduloMessages.toLowerCase.contains("zero"), moduloMessages)
  }

  test("select list: CONCAT converts a date, a boolean and an ObjectId to text") {
    val doc = rows("select _id, isActive, registered, concat(_id) as i, concat(isActive) as b, concat(registered) as d from people where id = 0").head
    assertEquals(doc.getString("i"), doc("_id").asObjectId().getValue.toHexString)
    assertEquals(doc.getString("b"), doc("isActive").asBoolean().getValue.toString)
    val iso = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC)
    assertEquals(doc.getString("d"), iso.format(java.time.Instant.ofEpochMilli(doc("registered").asDateTime().getValue)))
  }

  test("select list: CONCAT renders an array field as JSON text on every server version") {
    val doc  = rows("select tags, concat('t:', tags) as t from people where id = 0").head
    val tags = doc("tags").asArray().getValues.asScala.map(_.asString().getValue)
    assert(tags.nonEmpty)
    assertEquals(
      doc.getString("t"),
      "t:[" + tags
        .map(
          tag => "\"" + tag.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        )
        .mkString(",") + "]"
    )
  }

  test("select list: items that differ only in the case of a literal or a quoted name are separate fields") {
    val doc = rows("select concat(name, ' FROM ') as a, concat(name, ' from ') as b from people where id = 0").head
    assert(doc.getString("a").endsWith(" FROM "), doc.toString)
    assert(doc.getString("b").endsWith(" from "), doc.toString)
    val quoted = rows("select lower(\"Name\") as a, lower(\"name\") as b from people where id = 0").head
    assert(quoted("a").isNull, quoted.toString)
    assert(!quoted("b").isNull, quoted.toString)
  }

  test("select list: functions and expressions on the left side of WHERE are rejected") {
    List(
      "select name from people where age + 1 = 30",
      "select name from people where age - 1 = 30",
      "select name from people where age * 2 = 30",
      "select name from people where age / 2 = 30",
      "select name from people where age % 2 = 1",
      "select name from people where -age = 5",
      "select name from people where cast(age as varchar) = '5'",
      "select name from people where case when age > 1 then 1 else 0 end = 1"
    ).foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("expressions in WHERE are not supported"), s"$sql: ${e.getMessage}")
    }
    List("select name from people where lower(name) = 'x'", "select name from people where name = lower('x')").foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("functions in WHERE are not supported"), s"$sql: ${e.getMessage}")
    }
    // a literal on the left side is rejected, it would be a field named like the literal
    val literal = intercept[InvalidStatementException](MongoSqlQueryHolder("select name from people where 'x' = name"))
    assert(literal.getMessage.contains("the left side of a comparison in WHERE must be a column"), literal.getMessage)
  }

  test("select list: a literal or a position in GROUP BY is rejected") {
    List("select gender, count(*) from people group by 1", "select count(*) from people group by 'gender'").foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("positions and literals are not supported in GROUP BY"), s"$sql: ${e.getMessage}")
    }
  }

  test("select list: an aggregate function in ORDER BY needs grouping") {
    List("select name from people order by count(*)", "select name from people order by count(*) + 1").foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("an aggregate function in ORDER BY needs GROUP BY or an aggregate select list"), s"$sql: ${e.getMessage}")
    }
    assertEquals(rows("select count(*) as c from people order by count(*)").size, 1)
    assertEquals(rows("select gender, count(*) as c from people group by gender order by count(*) + 1").size, 2)
  }

  test("select list: literals and constant functions next to aggregates of an empty collection are one row") {
    TestDatabase.provider.dao("select_empty_literal").drop().result()
    val one = rows("select 1 as one, count(*) as c from select_empty_literal")
    assertEquals(one.size, 1)
    assertEquals(num(one.head, "one"), 1L)
    assertEquals(num(one.head, "c"), 0L)
    val lower = rows("select count(*) as c, lower('X') as l from select_empty_literal")
    assertEquals(lower.size, 1)
    assertEquals(lower.head.getString("l"), "x")
  }

  test("WHERE: a literal, NULL, a date or a value on the left side of a comparison is rejected") {
    List(
      "select name from people where 'x' = name",
      "select name from people where null is null",
      "select name from people where 'a' in ('a', 'b')",
      "select name from people where 'a' like 'a%'",
      "select name from people where 1 between 0 and 2",
      "select name from people where true = true",
      "select name from people where DATE '2020-01-01' = birthDate"
    ).foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("the left side of a comparison in WHERE must be a column"), s"$sql: ${e.getMessage}")
    }
  }

  test("a field path with a $ or an empty part is rejected in the select list, WHERE, ON, GROUP BY and ORDER BY") {
    List(
      "select name from people where \"$expr\" in (true, 1)",
      "select coalesce(\"$ROOT\", 0) as c from people",
      "select \"$NOW\" || '' as c from people",
      "select \"$name\" from people",
      "select name from people where \"\".name = 'x'",
      "select gender, count(*) from people group by \"$gender\"",
      "select name from people order by \"$name\"",
      "select p.name from people p join t11r4_orders o on p.\"$id\" = o.pid"
    ).foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("not a valid field path"), s"$sql: ${e.getMessage}")
    }
  }

  test("a JOIN finds a collection with a quoted name that contains a space") {
    val dao = TestDatabase.provider.dao("a o")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("pid" -> 1, "total" -> 10)).result()
    try {
      val joined = rows("select p.name, o.total from people p join \"a o\" o on p.id = o.pid")
      assertEquals(joined.size, 1)
      assertEquals(num(joined.head, "total"), 10L)
      assertEquals(rows("select p.name from people p join \"a o\" on p.id = \"a o\".pid").size, 1)
    }
    finally dao.drop().result()
  }

  test("ORDER BY a position or a literal is rejected instead of ignored") {
    List(
      "select name from people order by 1",
      "select name from people order by 'name'",
      "select count(*) as cnt from people order by 1",
      "select gender, count(*) as cnt from people group by gender order by 1"
    ).foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("positions and literals are not supported in ORDER BY"), s"$sql: ${e.getMessage}")
    }
  }

  private def withCaseCollection[T](name: String, docs: org.mongodb.scala.bson.collection.immutable.Document*)(body: => T): T = {
    val dao = TestDatabase.provider.dao(name)
    dao.drop().result()
    docs.foreach(
      doc => dao.insertOne(doc).result()
    )
    try body
    finally dao.drop().result()
  }

  test("aggregates over columns that differ only in case are different aggregates") {
    withCaseCollection(
      "aggregate_case",
      org.mongodb.scala.bson.collection.immutable.Document("Age" -> 1, "age" -> 10),
      org.mongodb.scala.bson.collection.immutable.Document("Age" -> 2, "age" -> 20)
    ) {
      val row = rows("select sum(Age) as a, SUM(age) as b, SUM(Age) as c from aggregate_case").head
      assertEquals(num(row, "a"), 3L)
      assertEquals(num(row, "b"), 30L)
      assertEquals(num(row, "c"), 3L)
    }
  }

  test("a column named like a TRIM keyword keeps its case in the select list") {
    withCaseCollection("keyword_case", org.mongodb.scala.bson.collection.immutable.Document("Leading" -> 1, "leading" -> 10)) {
      val row = rows("select Leading + 1 as x, leading + 1 as y from keyword_case").head
      assertEquals(num(row, "x"), 2L)
      assertEquals(num(row, "y"), 11L)
    }
  }

  test("a quoted value with a dot in WHERE is the whole text") {
    withCaseCollection(
      "dot_value",
      org.mongodb.scala.bson.collection.immutable.Document("a" -> "x.y"),
      org.mongodb.scala.bson.collection.immutable.Document("a" -> "y")
    ) {
      assertEquals(rows("select a from dot_value where a = \"x.y\"").map(_.getString("a")), List("x.y"))
      assertEquals(rows("select a from dot_value where a in (\"x.y\")").map(_.getString("a")), List("x.y"))
    }
  }

  test("a parenthesised column on the left side of WHERE is the column") {
    assertEquals(rows("select id from people where (id) = 1").size, 1)
    assertEquals(rows("select id from people where ((id)) = 1").size, 1)
  }

  test("a non-column on the left side of WHERE is rejected") {
    List("1 = id", "NULL = id", "@x = 1", "[1, 2] = id", "(id, age) = (1, 2)", "(select 1) = 1", "? = 1").foreach {
      condition =>
        val sql = s"select id from people where $condition"
        val e   = intercept[IllegalArgumentException](MongoSqlQueryHolder(sql))
        if (!condition.startsWith("?") && !condition.startsWith("@")) assert(e.getMessage.contains("must be a column"), s"$sql: ${e.getMessage}")
    }
  }

  test("ORDER BY a label that stands for a literal works, ORDER BY NULL is rejected") {
    val result = rows("select 'x' as k, name from people order by k, name")
    assert(result.nonEmpty)
    assertEquals(result.head.getString("k"), "x")
    val e = intercept[InvalidStatementException](MongoSqlQueryHolder("select name from people order by null"))
    assert(e.getMessage.contains("positions and literals are not supported in ORDER BY"), e.getMessage)
  }

  test("the same label for aggregates over columns that differ in case is ambiguous") {
    withCaseCollection("ambiguous_case", org.mongodb.scala.bson.collection.immutable.Document("Age" -> 1, "age" -> 10)) {
      val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("select sum(Age) as s, sum(age) as s from ambiguous_case"))
      assert(e.getMessage.contains("ambiguous column"), e.getMessage)
      // the same aggregate twice with other function name case is one column
      assertEquals(rows("select sum(Age) as s, SUM(Age) as s from ambiguous_case").size, 1)
    }
  }

  test("a TRIM keyword is lower-cased only directly inside the call") {
    withCaseCollection("keyword_nested", org.mongodb.scala.bson.collection.immutable.Document("Leading" -> "A", "leading" -> "B")) {
      val row = rows("select trim(lower(Leading)) as x, trim(lower(leading)) as y from keyword_nested").head
      assertEquals(row.getString("x"), "a")
      assertEquals(row.getString("y"), "b")
    }
  }

  test("a parenthesis inside a string does not change the expression key") {
    val row = rows("select trim('a(b') as x, trim('a(B') as y, lower('a(b') as l1, lower('a(B') as l2 from people where id = 1").head
    assertEquals(row.getString("x"), "a(b")
    assertEquals(row.getString("y"), "a(B")
    assertEquals(row.getString("l1"), "a(b")
    assertEquals(row.getString("l2"), "a(b")
  }

  test("a bare dotted value keeps the last part, a quoted one is the whole text") {
    withCaseCollection(
      "dot_bare",
      org.mongodb.scala.bson.collection.immutable.Document("a" -> "c"),
      org.mongodb.scala.bson.collection.immutable.Document("a" -> "b.c")
    ) {
      assertEquals(rows("select a from dot_bare where a = b.c").map(_.getString("a")), List("c"))
      assertEquals(rows("select a from dot_bare where a = \"b.c\"").map(_.getString("a")), List("b.c"))
    }
  }

  test("a JOIN on a schema-qualified collection or a subquery is rejected") {
    val schema = intercept[InvalidStatementException](MongoSqlQueryHolder("select p.id from people p join db.orders o on p.id = o.pid"))
    assert(schema.getMessage.contains("a JOIN on a collection of another database is not supported"), schema.getMessage)
    val sub = intercept[InvalidStatementException](MongoSqlQueryHolder("select p.id from people p join (select 1 as pid) o on p.id = o.pid"))
    assert(sub.getMessage.contains("a subquery in JOIN is not supported"), sub.getMessage)
  }

  test("a JOIN ON with AND is rejected as not a single equality") {
    val e = intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](
      MongoSqlQueryHolder("SELECT * FROM a JOIN b ON a.x = b.y AND a.z = b.w")
    )
    assert(e.getMessage.contains("single equality"), e.getMessage)
  }

  test("a JOIN ON with a non-equality comparison is rejected as not a single equality") {
    val e = intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](MongoSqlQueryHolder("SELECT * FROM a JOIN b ON a.x > b.y"))
    assert(e.getMessage.contains("single equality"), e.getMessage)
  }

  test("the same label for columns that differ only in case is ambiguous") {
    val e = intercept[IllegalArgumentException](MongoSqlQueryHolder("SELECT Age AS x, age AS x FROM people"))
    assert(e.getMessage.contains("ambiguous column 'x'"), e.getMessage)
    // the same column twice stays one column
    MongoSqlQueryHolder("SELECT age AS x, age AS x FROM people")
    val plain = intercept[IllegalArgumentException](MongoSqlQueryHolder("SELECT Age, age FROM people"))
    assert(plain.getMessage.contains("ambiguous column"), plain.getMessage)
  }

  test("ORDER BY a signed number is rejected") {
    List(
      "SELECT name FROM people ORDER BY -1",
      "SELECT name FROM people ORDER BY +2",
      "SELECT name FROM people ORDER BY -1.5",
      "SELECT name FROM people ORDER BY -(-1)",
      "SELECT name FROM people ORDER BY -'x'",
      "SELECT name FROM people ORDER BY -NULL",
      "SELECT count(*) FROM people ORDER BY -1"
    ).foreach {
      sql =>
        val e = intercept[InvalidStatementException](MongoSqlQueryHolder(sql))
        assert(e.getMessage.contains("positions and literals are not supported in ORDER BY"), e.getMessage)
    }
  }

  test("ORDER BY a signed column and a signed number in the select list keep working") {
    MongoSqlQueryHolder("SELECT name FROM people ORDER BY -age")
    val constant = rows("SELECT -1 AS m FROM people")
    assert(constant.nonEmpty)
    assertEquals(num(constant.head, "m"), -1L)
  }

  // ---- review 4.0.0 fixes ----

  private val reviewCollection = "review_fixes_sql"

  private def reviewSeed(): Unit = {
    MongoSqlQueryHolder(s"DELETE FROM $reviewCollection").run(TestDatabase.provider).resultList()
    List("('r1', 1, 1, 1, 'abc')", "('r2', 1, 2, 3, 'bcd')", "('r3', 2, 2, 7, 'ace')", "('r4', 2, 3, 10, 'zzz')").foreach(
      v => MongoSqlQueryHolder(s"INSERT INTO $reviewCollection (id, a, b, x, name) VALUES $v").run(TestDatabase.provider).resultList()
    )
  }

  private def reviewIds(where: String): List[String] =
    MongoSqlQueryHolder(s"SELECT id FROM $reviewCollection WHERE $where").run(TestDatabase.provider).resultList().map(_.getString("id")).sorted

  test("NOT BETWEEN excludes the bounds, BETWEEN includes them") {
    reviewSeed()
    assertEquals(reviewIds("x BETWEEN 3 AND 10"), List("r2", "r3", "r4"))
    assertEquals(reviewIds("x NOT BETWEEN 3 AND 10"), List("r1"))
    assertEquals(reviewIds("x NOT BETWEEN 1 AND 7"), List("r4"))
  }

  test("NOT with a parenthesed OR, AND, BETWEEN and NOT LIKE builds a valid filter") {
    reviewSeed()
    assertEquals(reviewIds("NOT (a = 1 OR b = 2)"), List("r4"))
    assertEquals(reviewIds("NOT (a = 1 AND b = 2)"), List("r1", "r3", "r4"))
    assertEquals(reviewIds("NOT (x BETWEEN 1 AND 5)"), List("r3", "r4"))
    assertEquals(reviewIds("NOT (name NOT LIKE 'a%')"), List("r1", "r3"))
  }

  test("a computed select expression with a 20000 character string literal does not overflow the stack") {
    reviewSeed()
    val long = "y" * 20000
    val rows = MongoSqlQueryHolder(s"SELECT CONCAT(name, '$long') AS c FROM $reviewCollection WHERE id = 'r1'").run(TestDatabase.provider).resultList()
    assertEquals(rows.size, 1)
    assertEquals(rows.head.getString("c"), "abc" + long)
  }

  test("NOT BETWEEN excludes documents without the field, NOT (BETWEEN) includes them") {
    reviewSeed()
    MongoSqlQueryHolder(s"INSERT INTO $reviewCollection (id, name) VALUES ('r5', 'nox')").run(TestDatabase.provider).resultList()
    assertEquals(reviewIds("x NOT BETWEEN 3 AND 10"), List("r1"))
    assertEquals(reviewIds("NOT (x BETWEEN 3 AND 10)"), List("r1", "r5"))
  }

  test("a literal with 5000 escaped apostrophes is matched without recursion") {
    reviewSeed()
    val quoted = "''" * 5000
    val rows   = MongoSqlQueryHolder(s"SELECT CONCAT(name, '$quoted') AS c FROM $reviewCollection WHERE id = 'r1'").run(TestDatabase.provider).resultList()
    assertEquals(rows.head.getString("c"), "abc" + "'" * 5000)
  }

  // ---- review 4.0.0: M3 flat OR/AND chains and depth limit ----

  private val chainCollection = "review_chain_sql"

  private def chainSeed(): Unit = {
    MongoSqlQueryHolder(s"DELETE FROM $chainCollection").run(TestDatabase.provider).resultList()
    (1 to 400).foreach(
      i => MongoSqlQueryHolder(s"INSERT INTO $chainCollection (id, n) VALUES ('c$i', $i)").run(TestDatabase.provider).resultList()
    )
  }

  private def firstMatch(sql: String): org.bson.BsonDocument =
    MongoSqlQueryHolder(sql).getAggregatePipeline.map(_.toBsonDocument).find(_.containsKey("$match")).get.getDocument("$match")

  test("M3: a chain of 300 OR terms returns the right rows") {
    chainSeed()
    val where = (1 to 300)
      .map(
        i => s"n = $i"
      )
      .mkString(" OR ")
    val rows = MongoSqlQueryHolder(s"SELECT n FROM $chainCollection WHERE $where").run(TestDatabase.provider).resultList()
    assertEquals(rows.size, 300)
    assertEquals(rows.map(_.get("n").get.asNumber().intValue()).sorted, (1 to 300).toList)
  }

  test("M3: a chain of 300 AND terms returns the right rows") {
    chainSeed()
    val where = (1 to 300)
      .map(
        i => s"n >= 0"
      )
      .mkString(" AND ") + " AND n = 5"
    val rows = MongoSqlQueryHolder(s"SELECT n FROM $chainCollection WHERE $where").run(TestDatabase.provider).resultList()
    assertEquals(rows.size, 1)
  }

  test("M3: a1 OR b2 OR c3 builds ONE $or with 3 elements") {
    val match1 = firstMatch(s"SELECT * FROM $chainCollection WHERE a = 1 OR b = 2 OR c = 3")
    assertEquals(match1.keySet().size(), 1)
    assert(match1.containsKey("$or"), match1.toJson)
    assertEquals(match1.getArray("$or").size(), 3, match1.toJson)
  }

  test("M3: a AND b AND c builds ONE $and with 3 elements") {
    val match1 = firstMatch(s"SELECT * FROM $chainCollection WHERE a = 1 AND b = 2 AND c = 3")
    assert(match1.containsKey("$and"), match1.toJson)
    assertEquals(match1.getArray("$and").size(), 3, match1.toJson)
  }

  test("M3: a OR b AND c keeps the precedence") {
    val match1 = firstMatch(s"SELECT * FROM $chainCollection WHERE a = 1 OR b = 2 AND c = 3")
    assertEquals(match1.getArray("$or").size(), 2, match1.toJson)
    assert(match1.getArray("$or").get(1).asDocument().containsKey("$and"), match1.toJson)
    assertEquals(match1.getArray("$or").get(1).asDocument().getArray("$and").size(), 2, match1.toJson)
  }

  test("M3: 20000 OR terms never end in a StackOverflowError") {
    val deepOr = (1 to 20000)
      .map(
        i => s"n = $i"
      )
      .mkString(" OR ")
    val outcome =
      try {
        MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE $deepOr")
        "ok"
      }
      catch {
        case _: StackOverflowError => "StackOverflowError"
        case _: Exception          => "ok"
      }
    assertNotEquals(outcome, "StackOverflowError")
  }

  test("M3: 20000 nested parentheses are rejected with an SQLException") {
    val deepParen = "(" * 20000 + "n = 1" + ")" * 20000
    val e         = intercept[java.sql.SQLException](MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE $deepParen"))
    assert(e.getMessage.contains("nested too deep"), e.getMessage)
  }

  test("M3: 200 nested parentheses still parse, 201 are rejected") {
    def sqlWith(depth: Int) = s"SELECT * FROM $chainCollection WHERE " + "(" * depth + "n = 1" + ")" * depth
    MongoSqlQueryHolder(sqlWith(200))
    intercept[java.sql.SQLException](MongoSqlQueryHolder(sqlWith(201)))
  }

  test("M3: parentheses in literals, quoted identifiers and comments do not count") {
    val quoted = "(" * 1000
    MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE name = '$quoted'")
    MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE name = 'it''s $quoted'")
    MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE name = 'x' -- $quoted\n")
    MongoSqlQueryHolder(s"SELECT * FROM $chainCollection /* $quoted */ WHERE name = 'x'")
    MongoSqlQueryHolder(s"""SELECT * FROM $chainCollection WHERE "a$quoted" = 'x'""")
  }

  test("parentheses behind a CR line comment or a // comment with a quote still count") {
    val nested    = "(" * 5000 + "a=1" + ")" * 5000
    val started   = System.nanoTime()
    val crComment = intercept[java.sql.SQLException](MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE a=1 --\r AND $nested"))
    assert(crComment.getMessage.contains("nested too deep"), crComment.getMessage)
    val slashComment = intercept[java.sql.SQLException](MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE a=1 // it's \n AND $nested"))
    assert(slashComment.getMessage.contains("nested too deep"), slashComment.getMessage)
    assert((System.nanoTime() - started) / 1000000 < 5000)
    // parentheses in a string literal and in a block comment still do not count
    MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE name = '${"(" * 1000}' /* ${"(" * 1000} */")
  }

  test("LIMIT and OFFSET literals must be integral") {
    List("LIMIT 0.5", "LIMIT -0.5", "LIMIT 2.7", "LIMIT 1 OFFSET 1.5").foreach {
      limit =>
        val e = intercept[IllegalArgumentException](MongoSqlQueryHolder(s"SELECT * FROM $chainCollection $limit"))
        assert(e.getMessage.contains("must be an integer between 0 and 2147483647"), e.getMessage)
    }
    MongoSqlQueryHolder(s"SELECT * FROM $chainCollection LIMIT 2 OFFSET 1")
  }

  test("likeToRegex builds an anchored prefix regex without a trailing wildcard for a prefix pattern") {
    assertEquals(MongoSqlQueryHolder.likeToRegex("abc%"), "^abc")
    assertEquals(MongoSqlQueryHolder.likeToRegex("abc%%"), "^abc")
    assertEquals(MongoSqlQueryHolder.likeToRegex("a.c%"), "^a\\.c")
    assertEquals(MongoSqlQueryHolder.likeToRegex("%"), "^")
  }

  test("likeToRegex keeps the end anchor for patterns that do not end with a percent") {
    assertEquals(MongoSqlQueryHolder.likeToRegex("%abc"), "^.*abc\\z")
    assertEquals(MongoSqlQueryHolder.likeToRegex("abc"), "^abc\\z")
    assertEquals(MongoSqlQueryHolder.likeToRegex("a%c"), "^a.*c\\z")
    assertEquals(MongoSqlQueryHolder.likeToRegex("a%c%"), "^a.*c")
  }

  test("LIKE with a prefix, suffix and infix pattern keeps its results") {
    def names(sql: String): Set[String] =
      MongoSqlQueryHolder(sql).run(TestDatabase.provider).resultList().map(_.getString("name")).toSet
    val prefix = names("select name from people where name like 'Mar%'")
    assert(prefix.nonEmpty)
    assert(prefix.forall(_.toLowerCase.startsWith("mar")), prefix.toString)
    val suffix = names("select name from people where name like '%son'")
    assert(suffix.forall(_.toLowerCase.endsWith("son")), suffix.toString)
    val infix = names("select name from people where name like '%ar%'")
    assert(infix.forall(_.toLowerCase.contains("ar")), infix.toString)
    assertEquals(names("select name from people where name like 'MAR%'"), prefix)
  }

  test("likeToRegex rejects a pattern with more than 10 percent wildcards") {
    assertEquals(MongoSqlQueryHolder.likeToRegex("a%b%c%d%e%f%g%h%i%j%k").isEmpty, false)
    val e = intercept[IllegalArgumentException](MongoSqlQueryHolder.likeToRegex("a%b%c%d%e%f%g%h%i%j%k%l"))
    assert(e.getMessage.contains("at most 10 % wildcards"), e.getMessage)
    intercept[IllegalArgumentException](MongoSqlQueryHolder.likeToRegex("%a" * 11))
  }

  test("likeToRegex does not count underscores and a run of percent signs counts once") {
    assertEquals(MongoSqlQueryHolder.likeToRegex("_" * 11), "^" + "." * 11 + "\\z")
    assertEquals(MongoSqlQueryHolder.likeToRegex("%%%%%%%%%%%%a%%%%%%%%%%%%b"), "^.*a.*b\\z")
    intercept[IllegalArgumentException](MongoSqlQueryHolder.likeToRegex("a%_" * 11))
  }

  test("likeToRegex without a wildcard limit accepts any number of percent signs") {
    assertEquals(MongoSqlQueryHolder.likeToRegex("%a" * 11, maxWildcards = None).isEmpty, false)
  }

  test("the LIKE regex ends with \\z, so a value with a trailing line break does not match") {
    val regex = java.util.regex.Pattern.compile(MongoSqlQueryHolder.likeToRegex("abc"), java.util.regex.Pattern.DOTALL)
    assert(regex.matcher("abc").find())
    assert(!regex.matcher("abc\n").find())
  }

  test("LIMIT and OFFSET accept a decimal literal with a zero fractional part") {
    MongoSqlQueryHolder(s"SELECT * FROM $chainCollection LIMIT 2.0 OFFSET 1.0")
    val limit = MongoSqlQueryHolder(s"SELECT * FROM $chainCollection LIMIT 2.0").getAggregatePipeline.map(_.toBsonDocument).find(_.containsKey("$limit")).get
    assertEquals(limit.get("$limit").asNumber().intValue(), 2)
    List("LIMIT 0.5", "LIMIT 2.7", "LIMIT -0.5", "LIMIT -1.0").foreach {
      limit =>
        intercept[IllegalArgumentException](MongoSqlQueryHolder(s"SELECT * FROM $chainCollection $limit"))
    }
  }

  test("a SQL text with 100000 opening brackets or parentheses fails fast") {
    List("[", "(").foreach {
      open =>
        val started = System.nanoTime()
        val e       = intercept[Exception](MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE a = " + open * 100000))
        assert(e.isInstanceOf[java.sql.SQLException] || e.isInstanceOf[IllegalArgumentException], e.toString)
        assert((System.nanoTime() - started) / 1000000 < 10000, s"took too long for $open")
    }
  }

  test("a long run of opening brackets fails fast whatever follows it") {
    List("]", "\n]", " ]", "\r\n]").foreach {
      tail =>
        val started = System.nanoTime()
        val e       = intercept[Exception](MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE a = " + "[" * 100000 + tail))
        assert(e.isInstanceOf[java.sql.SQLException], e.toString)
        assert((System.nanoTime() - started) / 1000000 < 10000, s"took too long for ${tail.replace("\n", "\\n").replace("\r", "\\r")}")
    }
  }

  test("a few brackets in a string literal still parse") {
    val holder = MongoSqlQueryHolder(s"SELECT * FROM $chainCollection WHERE a = 'x[1][2' AND b = '[y]'")
    assertEquals(holder.getCollection, chainCollection)
  }

  test("bracketScanLength sums the distance of every [ to the next terminator") {
    assertEquals(MongoSqlQueryHolder.bracketScanLength(""), 0L)
    assertEquals(MongoSqlQueryHolder.bracketScanLength("abc"), 0L)
    assertEquals(MongoSqlQueryHolder.bracketScanLength("a[b]c[d"), 4L)
    assertEquals(MongoSqlQueryHolder.bracketScanLength("[[]"), 3L)
    assertEquals(MongoSqlQueryHolder.bracketScanLength("[a\n[b\r[c"), 2L + 2L + 2L)
    assertEquals(MongoSqlQueryHolder.bracketScanLength("[" * 10), 55L)
  }

  private def withUsingOrders[T](body: => T): T = {
    val dao = TestDatabase.provider.dao("t27_orders")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("id" -> 1, "name" -> "Bowen Leon", "total" -> 10)).result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("id" -> 1, "name" -> "Other", "total" -> 20)).result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("id" -> 2, "name" -> "Third", "total" -> 30)).result()
    try body
    finally dao.drop().result()
  }

  private def usingRows(sql: String) = rows(sql).map(
    d => (d.getString("name"), d.getInteger("total").toInt)
  )

  test("JOIN USING one column returns the rows of the equivalent ON join") {
    withUsingOrders {
      val viaUsing = usingRows("select p.name as name, o.total as total from people p join t27_orders o using (id) where p.id = 1 order by o.total")
      val on       = usingRows("select p.name as name, o.total as total from people p join t27_orders o on p.id = o.id where p.id = 1 order by o.total")
      assertEquals(on, List(("Bowen Leon", 10), ("Bowen Leon", 20)))
      assertEquals(viaUsing, on)
    }
  }

  test("JOIN USING with two columns is rejected (only one column is supported)") {
    withUsingOrders {
      val e = intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](
        MongoSqlQueryHolder("select p.name from people p join t27_orders o using (id, name)")
      )
      assert(e.getMessage.contains("JOIN USING supports only one column"), e.getMessage)
    }
  }

  test("NATURAL JOIN is rejected at construction") {
    val e = intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](
      MongoSqlQueryHolder("select p.name from people p natural join t27_orders o")
    )
    assertEquals(e.getMessage, "NATURAL JOIN is not supported: name the join columns with ON or USING")
  }

  private def withUsingExtra[T](body: => T): T = {
    val dao = TestDatabase.provider.dao("t27_extra")
    dao.drop().result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("id" -> 1, "tag" -> "x")).result()
    try withUsingOrders(body)
    finally dao.drop().result()
  }

  private def notSupported(sql: String) =
    intercept[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException](MongoSqlQueryHolder(sql))

  test("JOIN USING on unaliased tables") {
    withUsingOrders {
      val r = rows("select people.name, t27_orders.total from people join t27_orders using (id) where people.id = 1 order by total")
      assertEquals(r.map(_.getInteger("total").toInt), List(10, 20))
    }
  }

  test("JOIN USING with a quoted alias and a quoted column") {
    withUsingOrders {
      val r = rows("select \"oo\".total as total from people \"pp\" join t27_orders \"oo\" using (\"id\") where \"pp\".id = 1 order by total")
      assertEquals(r.map(_.getInteger("total").toInt), List(10, 20))
    }
  }

  test("JOIN USING with an unqualified USING column in the select list and with *") {
    withUsingOrders {
      val ids = rows("select id, total from people p join t27_orders o using (id) where p.id = 1 order by total")
      assertEquals(ids.map(_.getInteger("id").toInt), List(1, 1))
      val all = rows("select * from people p join t27_orders o using (id) where p.id = 1 order by total")
      assertEquals(all.map(_.getInteger("total").toInt), List(10, 20))
    }
  }

  test("the same JOIN USING query returns the same rows when it runs twice (the cached parse tree is not changed)") {
    withUsingOrders {
      val sql   = "select p.name as name, o.total as total from people p join t27_orders o using (id) where p.id = 1 order by o.total"
      val first = usingRows(sql)
      assertEquals(usingRows(sql), first)
      assertEquals(first.size, 2)
    }
  }

  test("chained JOIN USING on the same column is allowed") {
    withUsingExtra {
      val r =
        rows("select o.total as total, e.tag as tag from people p join t27_orders o using (id) join t27_extra e using (id) where p.id = 1 order by o.total")
      assertEquals(r.map(_.getInteger("total").toInt), List(10, 20))
      assertEquals(r.map(_.getString("tag")), List("x", "x"))
    }
  }

  test("JOIN USING after another join on a different column or after ON or a comma join is rejected") {
    List(
      "select * from people p join t27_orders o using (id) join t27_extra e using (tag)",
      "select * from people p join t27_orders o on p.id = o.id join t27_extra e using (id)",
      "select * from people p, t27_orders o join t27_extra e using (id)"
    ).foreach {
      sql => assert(notSupported(sql).getMessage.contains("JOIN USING after another join is ambiguous without a schema"), sql)
    }
  }

  test("JOIN USING with a qualified column is rejected") {
    val e = notSupported("select * from people p join t27_orders o using (p.id)")
    assert(e.getMessage.contains("JOIN USING needs an unqualified column name"), e.getMessage)
  }

  test("chained JOIN USING compares the column names exactly: id and ID differ, id and \"id\" are the same") {
    withUsingExtra {
      val e = notSupported("select * from people p join t27_orders o using (id) join t27_extra e using (ID)")
      assert(e.getMessage.contains("JOIN USING after another join is ambiguous without a schema"), e.getMessage)
      val r = rows("select o.total as total from people p join t27_orders o using (id) join t27_extra e using (\"id\") where p.id = 1 order by o.total")
      assertEquals(r.map(_.getInteger("total").toInt), List(10, 20))
    }
  }

  // outer joins and null join keys: left rows a (k 1), b (k 2, no match), n (k null), m (k missing); right rows r1 (k 1), rn (k null), rm (k missing)
  private def withKeyTables[T](body: => T): T = {
    import org.mongodb.scala.bson.BsonNull
    import org.mongodb.scala.bson.collection.immutable.Document
    val left  = TestDatabase.provider.dao("t27b_left")
    val right = TestDatabase.provider.dao("t27b_right")
    left.drop().result()
    right.drop().result()
    left.insertOne(Document("name" -> "a", "k" -> 1)).result()
    left.insertOne(Document("name" -> "b", "k" -> 2)).result()
    left.insertOne(Document("name" -> "n", "k" -> BsonNull())).result()
    left.insertOne(Document("name" -> "m")).result()
    right.insertOne(Document("v" -> "r1", "k" -> 1)).result()
    right.insertOne(Document("v" -> "rn", "k" -> BsonNull())).result()
    right.insertOne(Document("v" -> "rm")).result()
    try body
    finally {
      left.drop().result()
      right.drop().result()
    }
  }

  private def keyRows(sql: String): List[(String, Option[String])] =
    rows(sql).map(
      d => (d.get("name").get.asString.getValue, d.get("v").filterNot(_.isNull).map(_.asString.getValue))
    )

  private val keyOn = "select l.name as name, r.v as v from t27b_left l %s join t27b_right r %s %s order by name"

  test("an inner join drops base rows with a null or missing key and matches no null or missing key of the joined collection") {
    withKeyTables {
      assertEquals(keyRows(keyOn.format("", "on l.k = r.k", "")), List(("a", Some("r1"))))
      assertEquals(keyRows(keyOn.format("inner", "using (k)", "")), List(("a", Some("r1"))))
    }
  }

  test("LEFT JOIN ON keeps the unmatched base rows with NULL joined columns, also those with a null or missing key") {
    withKeyTables {
      val expected = List(("a", Some("r1")), ("b", None), ("m", None), ("n", None))
      assertEquals(keyRows(keyOn.format("left", "on l.k = r.k", "")), expected)
      assertEquals(keyRows(keyOn.format("left outer", "on l.k = r.k", "")), expected)
    }
  }

  test("LEFT JOIN USING keeps the unmatched base rows with NULL joined columns") {
    withKeyTables {
      assertEquals(keyRows(keyOn.format("left", "using (k)", "")), List(("a", Some("r1")), ("b", None), ("m", None), ("n", None)))
    }
  }

  test("a WHERE on the joined column of a LEFT JOIN filters after the join: = drops unmatched rows, IS NULL keeps only them") {
    withKeyTables {
      assertEquals(
        keyRows("select l.name as name, r.v as v from t27b_left l left join t27b_right r on l.k = r.k where r.v = 'r1' order by name"),
        List(("a", Some("r1")))
      )
      assertEquals(
        keyRows("select l.name as name, r.v as v from t27b_left l left join t27b_right r on l.k = r.k where r.v is null order by name"),
        List(("b", None), ("m", None), ("n", None))
      )
    }
  }

  test("RIGHT JOIN and FULL JOIN are rejected at construction") {
    List("right", "right outer", "full", "full outer").foreach {
      kind =>
        val e = notSupported(s"select * from t27b_left l $kind join t27b_right r on l.k = r.k")
        assert(e.getMessage.contains(s"${kind.split(" ").head.toUpperCase} JOIN is not supported"), e.getMessage)
    }
    notSupported("select * from t27b_left l right join t27b_right r using (k)")
  }

  test("a comma join never matches a null or missing key") {
    withKeyTables {
      assertEquals(keyRows("select l.name as name, r.v as v from t27b_left l, t27b_right r where l.k = r.k order by name"), List(("a", Some("r1"))))
    }
  }

  test("join kinds outside the allow-list are rejected with their name") {
    withKeyTables {
      List(
        "select * from t27b_left l right join t27b_right r using (k)"         -> "RIGHT JOIN is not supported",
        "select * from t27b_left l full outer join t27b_right r on l.k = r.k" -> "FULL JOIN is not supported",
        "select * from t27b_left l left semi join t27b_right r on l.k = r.k"  -> "LEFT SEMI JOIN is not supported",
        "select * from t27b_left l cross apply t27b_right r"                  -> "CROSS APPLY is not supported",
        "select * from t27b_left l outer apply t27b_right r"                  -> "OUTER APPLY is not supported"
      ).foreach {
        case (sql, message) => assert(notSupported(sql).getMessage.contains(message), sql)
      }
    }
  }

  test("GLOBAL, FETCH and WITHIN joins are rejected with their own message") {
    val global = notSupported("select * from t27b_left l global join t27b_right r on l.k = r.k")
    assert(global.getMessage.contains("GLOBAL JOIN is not supported"), global.getMessage)
    val fetch = notSupported("select * from t27b_left l join fetch t27b_right r on l.k = r.k")
    assert(fetch.getMessage.contains("FETCH"), fetch.getMessage)
    assert(fetch.getMessage.contains("is not supported"), fetch.getMessage)
    List("INNER", "CROSS", "LEFT").foreach(
      kind => assert(!fetch.getMessage.contains(kind), fetch.getMessage)
    )
    val within = notSupported("select * from t27b_left l join t27b_right r within (1 hour) on l.k = r.k")
    assert(within.getMessage.contains("JOIN ... WITHIN is not supported"), within.getMessage)
  }

  test("a LEFT JOIN without ON or USING is rejected") {
    val e = notSupported("select * from t27b_left l left join t27b_right r")
    assert(e.getMessage.contains("LEFT JOIN needs ON or USING"), e.getMessage)
  }

  test("STRAIGHT_JOIN with ON runs as an inner join") {
    withKeyTables {
      assertEquals(keyRows("select l.name as name, r.v as v from t27b_left l straight_join t27b_right r on l.k = r.k order by name"), List(("a", Some("r1"))))
    }
  }

  test("COUNT(*) counts the unmatched rows of a LEFT JOIN, COUNT(column) does not") {
    withKeyTables {
      val all     = rows("select count(*) as c from t27b_left l left join t27b_right r on l.k = r.k").head
      val matched = rows("select count(r.v) as c from t27b_left l left join t27b_right r on l.k = r.k").head
      assertEquals(all.get("c").get.asNumber().longValue(), 4L)
      assertEquals(matched.get("c").get.asNumber().longValue(), 1L)
    }
  }

  test("an inner join after a LEFT JOIN drops the unmatched rows, a LEFT JOIN after it keeps them") {
    withKeyTables {
      val inner = "select l.name as name, r2.v as v from t27b_left l left join t27b_right r on l.k = r.k join t27b_right r2 on r.k = r2.k order by name"
      assertEquals(keyRows(inner), List(("a", Some("r1"))))
      val outer = "select l.name as name, r2.v as v from t27b_left l left join t27b_right r on l.k = r.k left join t27b_right r2 on r.k = r2.k order by name"
      assertEquals(keyRows(outer), List(("a", Some("r1")), ("b", None), ("m", None), ("n", None)))
    }
  }

  test("an unqualified USING column of an unmatched LEFT JOIN row reads the base value") {
    withKeyTables {
      val byName = rows("select name, k from t27b_left l left join t27b_right r using (k) order by name")
        .map(
          d => d.get("name").get.asString.getValue -> d.get("k")
        )
        .toMap
      assertEquals(byName("b").map(_.asNumber().intValue()), Some(2))
    }
  }

  test("a WHERE on base columns only keeps the unmatched rows of a LEFT JOIN") {
    withKeyTables {
      assertEquals(
        keyRows("select l.name as name, r.v as v from t27b_left l left join t27b_right r on l.k = r.k where l.name <> 'a' order by name"),
        List(("b", None), ("m", None), ("n", None))
      )
    }
  }

  test("a LEFT JOIN on a nested key path keeps the row whose nested key is missing") {
    import org.mongodb.scala.bson.collection.immutable.Document
    val left  = TestDatabase.provider.dao("t27b_nleft")
    val right = TestDatabase.provider.dao("t27b_nright")
    left.drop().result()
    right.drop().result()
    left.insertOne(Document("name" -> "x", "n" -> Document("k" -> 1))).result()
    left.insertOne(Document("name" -> "y")).result()
    right.insertOne(Document("v" -> "r1", "n" -> Document("k" -> 1))).result()
    right.insertOne(Document("v" -> "rm")).result()
    try {
      assertEquals(
        keyRows("select l.name as name, r.v as v from t27b_nleft l left join t27b_nright r on l.n.k = r.n.k order by name"),
        List(("x", Some("r1")), ("y", None))
      )
    }
    finally {
      left.drop().result()
      right.drop().result()
    }
  }

  test("more join kinds are rejected with a message that names them") {
    withKeyTables {
      List(
        "select * from t27b_left l outer join t27b_right r on l.k = r.k"         -> "OUTER JOIN is not supported",
        "select * from t27b_left l, outer t27b_right r"                          -> "OUTER JOIN is not supported",
        "select * from t27b_left l asof join t27b_right r on l.k = r.k"          -> "ASOF JOIN is not supported",
        "select * from t27b_left l any join t27b_right r on l.k = r.k"           -> "ANY JOIN is not supported",
        "select * from t27b_left l array join t27b_right r on l.k = r.k"         -> "ARRAY JOIN is not supported",
        "select * from t27b_left l left straight_join t27b_right r on l.k = r.k" -> "LEFT STRAIGHT_JOIN is not supported"
      ).foreach {
        case (sql, message) => assert(notSupported(sql).getMessage.contains(message), sql)
      }
    }
  }

  test("comma, plain, INNER and CROSS joins without ON stay allowed") {
    withKeyTables {
      List(
        "select * from t27b_left l, t27b_right r where l.k = r.k",
        "select * from t27b_left l join t27b_right r where l.k = r.k",
        "select * from t27b_left l inner join t27b_right r where l.k = r.k",
        "select * from t27b_left l cross join t27b_right r"
      ).foreach(
        sql => MongoSqlQueryHolder(sql)
      )
    }
  }

  test("a local key that is an empty array matches nothing in an inner join and keeps the row in a LEFT JOIN") {
    import org.mongodb.scala.bson.collection.immutable.Document
    withKeyTables {
      val left = TestDatabase.provider.dao("t27b_left")
      left.insertOne(Document("name" -> "e", "k" -> List.empty[Int])).result()
      assertEquals(keyRows(keyOn.format("", "on l.k = r.k", "")), List(("a", Some("r1"))))
      assertEquals(keyRows(keyOn.format("left", "on l.k = r.k", "")), List(("a", Some("r1")), ("b", None), ("e", None), ("m", None), ("n", None)))
    }
  }

  private def idsOf(sql: String): List[Int] = rows(sql).map(_.getLong("id").toInt)

  test("H2 MySQL LIMIT offset, count skips the offset") {
    val expected = idsOf("select id from people order by id limit 3 offset 2")
    assertEquals(expected.size, 3)
    assertEquals(idsOf("select id from people order by id limit 2, 3"), expected)
    assertEquals(idsOf("select id from people order by id limit 2,3"), expected)
  }

  test("H2 FETCH FIRST n ROWS ONLY, OFFSET with FETCH NEXT and TOP n limit the rows") {
    val firstThree = idsOf("select id from people order by id limit 3")
    assertEquals(idsOf("select id from people order by id fetch first 3 rows only"), firstThree)
    assertEquals(idsOf("select top 3 id from people order by id"), firstThree)
    assertEquals(idsOf("select id from people order by id offset 2 rows fetch next 3 rows only"), idsOf("select id from people order by id limit 3 offset 2"))
  }

  test("FETCH FIRST ROW ONLY and FETCH NEXT ROW ONLY without a count return one row") {
    val first = idsOf("select id from people order by id limit 1")
    assertEquals(idsOf("select id from people order by id fetch first row only"), first)
    assertEquals(idsOf("select id from people order by id fetch next row only"), first)
    assertEquals(idsOf("select id from people order by id offset 2 rows fetch next row only"), idsOf("select id from people order by id limit 1 offset 2"))
  }

  test("H2 clauses that were ignored are rejected with their name") {
    List(
      "with a as (select id from people) select id from a"      -> "WITH",
      "select id from (select id from people) s"                -> "subquery in FROM",
      "select first 2 id from people"                           -> "FIRST",
      "select id from people qualify id > 1"                    -> "QUALIFY",
      "select id from people for update"                        -> "FOR UPDATE",
      "select id into copy_of_people from people"               -> "INTO",
      "select id from people order by id nulls first"           -> "NULLS FIRST",
      "select distinct on (name) name from people"              -> "DISTINCT ON",
      "select name from people group by rollup (name)"          -> "ROLLUP",
      "select name from people group by grouping sets ((name))" -> "GROUPING SETS",
      "select top 5 percent id from people"                     -> "PERCENT",
      "select top 5 with ties id from people order by id"       -> "WITH TIES",
      "select top 5 id from people limit 2"                     -> "combination"
    ).foreach {
      case (sql, fragment) => assert(notSupported(sql).getMessage.contains(fragment), sql)
    }
  }
}
