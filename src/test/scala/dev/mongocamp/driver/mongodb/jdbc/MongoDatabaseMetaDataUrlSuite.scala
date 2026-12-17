package dev.mongocamp.driver.mongodb.jdbc

class MongoDatabaseMetaDataUrlSuite extends munit.FunSuite {
  private def strip(url: String) = MongoDatabaseMetaData.withoutCredentials(url)

  test("slash in password is removed with the credentials") {
    val r = strip("mongodb://u:p/ss@host:27017/db")
    assertEquals(r, "mongodb://host:27017/db")
  }

  test("at sign in password is removed with the credentials") {
    val r = strip("mongodb://u:p@ss@host/db")
    assertEquals(r, "mongodb://host/db")
  }

  test("srv url with slash and at sign in password and query") {
    val r = strip("mongodb+srv://u:a@b/c@h.example/db?x=y@z")
    assertEquals(r, "mongodb+srv://h.example/db?x=y@z")
    assert(!r.contains("u:a"))
  }

  test("url without credentials is unchanged") {
    assertEquals(strip("mongodb://host:27017/db"), "mongodb://host:27017/db")
    assertEquals(strip("mongodb://h1:1,h2:2/db?replicaSet=rs"), "mongodb://h1:1,h2:2/db?replicaSet=rs")
  }

  test("at sign after the host in path or query is untouched") {
    assertEquals(strip("mongodb://host/db?x=y@z"), "mongodb://host/db?x=y@z")
    assertEquals(strip("mongodb://host/a@b"), "mongodb://host/a@b")
    assertEquals(strip("mongodb://host?x=y@z"), "mongodb://host?x=y@z")
  }

  test("simple credentials are removed") {
    assertEquals(strip("mongodb://u:p@host:27017/db"), "mongodb://host:27017/db")
  }
}
