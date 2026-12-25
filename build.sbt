import sbt.uri

name := jsonHandler.value.stringValue("package.json", "name")

organization := jsonHandler.value.stringValue("package.json", "organization")

val MongoCampHomepage = "https://www.mongocamp.dev"

organizationHomepage := Some(uri(MongoCampHomepage))

homepage := Some(uri("https://mongodb-driver.mongocamp.dev"))

scmInfo := Some(ScmInfo(uri("https://github.com/MongoCamp/mongodb-driver"), "scm:https://github.com/MongoCamp/mongodb-driver.git"))

developers := List(
  Developer(id = "mongocamp", name = "MongoCamp-Team", email = "info@mongocamp.dev", url = uri(MongoCampHomepage)),
  Developer(id = "sfxcode", name = "Tom", email = "tom@mongocamp.dev", url = uri(MongoCampHomepage)),
  Developer(id = "quadstingray", name = "QuadStingray", email = "simon@mongocamp.dev", url = uri(MongoCampHomepage))
)

licenses += ("Apache-2.0", uri("https://www.apache.org/licenses/LICENSE-2.0.html"))

// Scala 3 artifacts are built against the current Scala 3 LTS line, so projects on LTS can use them.
// Do not raise the Scala 3 version beyond the LTS line in dependency updates.
crossScalaVersions := Seq("3.9.0", "2.13.18")

scalaVersion := crossScalaVersions.value.last

scalacOptions ++= Seq("-deprecation", "-Wunused:imports")
scalacOptions ++= (CrossVersion.partialVersion(scalaVersion.value) match {
  case Some((2, _)) => Seq("-Xsource:3")
  case _            => Seq.empty
})

// suites must run sequentially: they share one test database (TestDatabase.provider, DAO singletons that work on the same collections such as people) and
// global test seams: the parse cache and parseCount, BsonConverter.converterPlugin, RelationCache.relationCaching, SchemaExplorer.countQueries and
// SchemaExplorer.pipelineListener, ClassUtil.reflectionLookups and CirceCodecs.dateParseFallbacks
Test / parallelExecution := false

lazy val mongodb = (project in file("."))
  .enablePlugins(BuildInfoPlugin)
  .settings(buildInfoKeys ++= Seq[BuildInfoKey](name, version, scalaVersion, sbtVersion), buildInfoPackage := "dev.mongocamp.driver.mongodb")

buildInfoOptions += BuildInfoOption.BuildTime

// fallback for Maven Central, which rejects requests for a while when there were too many of them (also set in project/plugins.sbt)
val MavenCentralMirror = "Google Maven Central Mirror".at("https://maven-central.storage-download.googleapis.com/maven2/")

resolvers += MavenCentralMirror

// only for this build: projects that use the library resolve from their own repositories
pomIncludeRepository := {
  repository => repository.name != MavenCentralMirror.name && !repository.root.startsWith("file:")
}

resolvers += "Sonatype OSS Snapshots".at("https://oss.sonatype.org/content/repositories/snapshots")

libraryDependencies += "joda-time" % "joda-time" % "2.15.2"

libraryDependencies += "com.github.ben-manes.caffeine" % "caffeine" % "3.3.1"

val circeVersion = "0.14.17"

libraryDependencies ++= Seq("io.circe" %% "circe-core", "io.circe" %% "circe-generic", "io.circe" %% "circe-parser").map(_ % circeVersion)

libraryDependencies += ("org.mongodb.scala" %% "mongo-scala-driver" % "5.17.0").cross(CrossVersion.for3Use2_13)

val MongoJavaServerVersion = "1.47.0"

libraryDependencies += "de.bwaldvogel" % "mongo-java-server" % MongoJavaServerVersion % Provided

libraryDependencies += "de.bwaldvogel" % "mongo-java-server-h2-backend" % MongoJavaServerVersion % Provided

libraryDependencies += "org.xerial.snappy" % "snappy-java" % "1.1.10.12" % Provided

libraryDependencies += "com.github.luben" % "zstd-jni" % "1.6.0-2" % Provided

libraryDependencies += "org.apache.lucene" % "lucene-queryparser" % "10.6.1"

libraryDependencies += "com.github.pathikrit" %% "better-files" % "3.9.2"

libraryDependencies += "com.typesafe" % "config" % "1.4.10"

libraryDependencies += "com.typesafe.scala-logging" %% "scala-logging" % "4.0.0"

//libraryDependencies += "org.scala-lang.modules" %% "scala-collection-compat" % "2.12.0"

libraryDependencies += "com.vdurmont" % "semver4j" % "3.1.0"

libraryDependencies += "com.github.jsqlparser" % "jsqlparser" % "5.4"

scalafmtOnCompile := false

coverageMinimumStmtTotal := 70

coverageFailOnMinimum := true

jsonFiles += (baseDirectory.value / "package.json")
