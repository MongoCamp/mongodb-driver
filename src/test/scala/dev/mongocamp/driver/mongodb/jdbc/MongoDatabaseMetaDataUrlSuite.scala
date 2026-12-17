package dev.mongocamp.driver.mongodb.jdbc

class MongoDatabaseMetaDataUrlSuite extends munit.FunSuite {
  private val noDns: com.mongodb.spi.dns.DnsClient = (_, _) => java.util.Collections.emptyList[String]()

  private def strip(url: String) = {
    val r = MongoDatabaseMetaData.withoutCredentials(url)
    // getURL output must be a valid connection string again (url-only: options that need credentials are not used here)
    if (r != "mongodb://" && r != "mongodb+srv://") {
      assert(new com.mongodb.ConnectionString(r, noDns).getHosts.size() > 0)
      assertEquals(MongoDatabaseMetaData.withoutCredentials(r), r)
    }
    r
  }

  // The Java driver (ConnectionString) rejects an unescaped / or @ in the password, so such URLs never reach getURL; if one does, nothing of it may be shown.
  test("urls with unescaped slash or at sign in the password show no credentials") {
    List("mongodb://u:p/ss@host:27017/db", "mongodb://u:p@ss@host/db", "mongodb+srv://u:a@b/c@h.example/db?x=y@z").foreach {
      url =>
        val r = strip(url)
        assert(!r.contains("u:"), r)
        assert(!r.contains("ss"), r)
        assert(!r.contains("a@b"), r)
    }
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

  test("hash in the password is removed with the credentials") {
    assertEquals(strip("mongodb://u:p#ss@host/db"), "mongodb://host/db")
    assertEquals(strip("mongodb://u:p#ss@h1:1,h2:2/db?replicaSet=rs"), "mongodb://h1:1,h2:2/db?replicaSet=rs")
  }

  test("at sign in the database name keeps host, port and database") {
    assertEquals(strip("mongodb://host:27017/db@x"), "mongodb://host:27017/db@x")
    assertEquals(strip("mongodb://h1:1,h2:2/db@x"), "mongodb://h1:1,h2:2/db@x")
    assertEquals(strip("mongodb://[::1]:27017/db@x"), "mongodb://[::1]:27017/db@x")
  }

  test("credentials never appear when the database name or query contains an at sign") {
    List(
      "mongodb://u:p@h:1/db@x"                  -> "mongodb://h:1/db@x",
      "mongodb://u:p@host:27017/db@x"           -> "mongodb://host:27017/db@x",
      "mongodb://u:p@h1:1,h2:2/db@x"            -> "mongodb://h1:1,h2:2/db@x",
      "mongodb://u:p@[::1]:27017/db@x"          -> "mongodb://[::1]:27017/db@x",
      "mongodb://u:p@[::1]/db@x"                -> "mongodb://[::1]/db@x",
      "mongodb://u:p@h:1/db#a@b"                -> "mongodb://h:1/db%23a@b",
      "mongodb://u:p#q@h:1/db@x"                -> "mongodb://h:1/db@x",
      "mongodb://u:p@h:1/db@x?replicaSet=rs"    -> "mongodb://h:1/db@x?replicaSet=rs",
      "mongodb://u:p@host/db@x"                 -> "mongodb://host/db@x",
      "mongodb+srv://u:p@c.example.com/db@x"    -> "mongodb+srv://c.example.com/db@x"
    ).foreach {
      case (url, expected) =>
        assertEquals(strip(url), expected)
    }
  }

  test("unix socket host stays percent encoded") {
    assertEquals(strip("mongodb://u:p@%2Ftmp%2Fmongodb-27017.sock/db"), "mongodb://%2Ftmp%2Fmongodb-27017.sock/db")
  }

  test("reserved characters in the database name stay encoded") {
    val r = strip("mongodb://h/db%3Fw%3D1")
    assertEquals(new com.mongodb.ConnectionString(r, noDns).getDatabase, "db?w=1")
    assertEquals(new com.mongodb.ConnectionString(r, noDns).getHosts.size(), 1)
  }

  test("plus in the database and collection name stays encoded") {
    val r = strip("mongodb://h/db%2Bx.coll%2By")
    assertEquals(new com.mongodb.ConnectionString(r, noDns).getDatabase, "db+x")
    assertEquals(new com.mongodb.ConnectionString(r, noDns).getCollection, "coll+y")
  }

  test("space in the collection name stays encoded and the url is a valid URI") {
    val r = strip("mongodb://h/db.coll%20y")
    assertEquals(new com.mongodb.ConnectionString(r, noDns).getDatabase, "db")
    assertEquals(new com.mongodb.ConnectionString(r, noDns).getCollection, "coll y")
    assert(!r.contains(" "), r)
    new java.net.URI(r)
  }
}
