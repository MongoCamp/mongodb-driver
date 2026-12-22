package dev.mongocamp.driver.mongodb

import io.circe.parser.parse
import java.io.File
import java.util.regex.Pattern
import java.util.zip.ZipFile
import scala.io.Source
import scala.jdk.CollectionConverters._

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

  private def reflectionNames: List[String] = {
    val json = parse(readResource("reflection-config.json")).toOption.get
    json.asArray.get.toList.flatMap(_.hcursor.get[String]("name").toOption)
  }

  private val mainLocation = dev.mongocamp.driver.mongodb.bson.BsonConverter.getClass.getProtectionDomain.getCodeSource.getLocation

  // all non-class resources of the library itself (classes directory or jar), not of the whole classpath
  private def libraryResources: List[String] = {
    val location = new File(mainLocation.toURI)
    val names    =
      if (location.isDirectory) {
        val root   = location.toPath
        val stream = java.nio.file.Files.walk(root)
        try
          stream
            .iterator()
            .asScala
            .filter(java.nio.file.Files.isRegularFile(_))
            .map(
              p => root.relativize(p).toString.replace(File.separatorChar, '/')
            )
            .toList
        finally stream.close()
      }
      else {
        val zip = new ZipFile(location)
        try zip.entries().asScala.filterNot(_.isDirectory).map(_.getName).toList
        finally zip.close()
      }
    names.filterNot(_.endsWith(".class"))
  }

  test("reflection config only names library classes") {
    val json     = parse(readResource("reflection-config.json")).toOption.get
    val entries  = json.asArray.get.toList
    val expected = List(
      "dev.mongocamp.driver.mongodb.Aggregate$ZeroDividendStrategy$",
      "dev.mongocamp.driver.mongodb.database.TopologyType$",
      "dev.mongocamp.driver.mongodb.server.ServerBackend$",
      "dev.mongocamp.driver.mongodb.sql.SQLCommandType$",
      "dev.mongocamp.driver.mongodb.sync.SyncDirection$",
      "dev.mongocamp.driver.mongodb.sync.SyncStrategy$"
    )
    assertEquals(entries.flatMap(_.hcursor.get[String]("name").toOption).sorted, expected)
    entries.foreach {
      entry =>
        val name = entry.hcursor.get[String]("name").toOption.get
        assert(name.startsWith("dev.mongocamp."), s"$name is not a library class")
        val cls = Class.forName(name, false, getClass.getClassLoader)
        assertEquals(cls.getProtectionDomain.getCodeSource.getLocation, mainLocation, s"$name is not a main class")
        List("allDeclaredFields", "allDeclaredMethods", "allPublicMethods").foreach(
          flag => assertEquals(entry.hcursor.get[Boolean](flag).toOption, Some(true), s"$name $flag")
        )
    }
  }

  test("resource config only names library resources") {
    val patterns  = includePatterns
    val resources = libraryResources
    assertEquals(patterns.sorted, List("META-INF/services/java\\.sql\\.Driver", "reference\\.conf"))
    assert(resources.contains("reference.conf"))
    patterns.foreach {
      pattern =>
        assert(
          resources.exists(
            r => Pattern.matches(pattern, r)
          ),
          s"pattern $pattern matches no resource of the library"
        )
    }
    List(
      "application.conf",
      "logback.xml",
      "META-INF/maven/x/y/pom.properties",
      "native/lib.so",
      "native/lib.dll",
      "native/lib.dylib",
      "native/lib.a",
      "native/lib.jnilib"
    ).foreach {
      foreign =>
        patterns.foreach(
          pattern => assert(!Pattern.matches(pattern, foreign), s"pattern $pattern matches foreign resource $foreign")
        )
    }
  }

  test("no build time initialization") {
    assert(!readResource("native-image.properties").contains("--initialize-at-build-time"))
  }

  test("only https is enabled") {
    assertEquals(propertyValues("--enable-url-protocols"), List("https"))
  }

}
