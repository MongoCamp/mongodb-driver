package dev.mongocamp.driver.mongodb

import io.circe.parser.parse
import java.util.regex.Pattern
import scala.io.Source

class NativeImageConfigSuite extends munit.FunSuite {

  private val basePath = "META-INF/native-image/dev.mongocamp/mongodb-driver/"

  private def readResource(name: String): String = {
    val stream = getClass.getClassLoader.getResourceAsStream(basePath + name)
    assert(stream != null, s"missing classpath resource $basePath$name")
    val source = Source.fromInputStream(stream, "UTF-8")
    try source.mkString
    finally source.close()
  }

  private def propertyValues(option: String): List[String] = {
    val properties = readResource("native-image.properties")
    val pattern    = (Pattern.quote(option) + "=([^\\s\\\\]+)").r
    pattern.findFirstMatchIn(properties).map(_.group(1).split(",").map(_.trim).filter(_.nonEmpty).toList).getOrElse(Nil)
  }

  private def includePatterns: List[String] = {
    val json = parse(readResource("resource-config.json")).toOption.get
    json.hcursor.downField("resources").downField("includes").as[List[io.circe.Json]].toOption.get.flatMap(_.hcursor.get[String]("pattern").toOption)
  }

  private val mainLocation = dev.mongocamp.driver.mongodb.bson.BsonConverter.getClass.getProtectionDomain.getCodeSource.getLocation

  private def assertLoadsFromMain(name: String): Unit = {
    val cls = Class.forName(name)
    assertEquals(cls.getProtectionDomain.getCodeSource.getLocation, mainLocation, s"$name is not a main class")
  }

  private def matchesAny(resource: String): Boolean = includePatterns.exists(p => Pattern.matches(p, resource))

  test("build time classes exist") {
    val classes = propertyValues("--initialize-at-build-time")
    assert(classes.nonEmpty)
    classes.foreach(assertLoadsFromMain)
  }

  test("reflection classes exist") {
    val json  = parse(readResource("reflection-config.json")).toOption.get
    val names = json.asArray.get.toList.flatMap(_.hcursor.get[String]("name").toOption).filter(_.startsWith("dev.mongocamp"))
    assert(names.nonEmpty)
    names.foreach(assertLoadsFromMain)
  }

  test("resources are matched") {
    assert(matchesAny("schema/schema_stage11_group.json"))
    assert(matchesAny("reference.conf"))
    List("schema", "data", "lambda").foreach(name => assert(!matchesAny(name), s"$name must not match"))
  }

  test("only https is enabled") {
    assertEquals(propertyValues("--enable-url-protocols"), List("https"))
  }

}
