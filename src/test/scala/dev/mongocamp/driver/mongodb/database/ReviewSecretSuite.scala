package dev.mongocamp.driver.mongodb.database

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.json.CirceConverter

/** RED until `Secret` exists and `MongoConfig.password` is an `Option[Secret]`. */
class ReviewSecretSuite extends munit.FunSuite {

  private val clear = "s3cr3t-pw"

  private def config = MongoConfig("secret_test", userName = Some("user"), password = Some(Secret(clear)))

  test("Secret.toString is masked and reveal returns the value") {
    assertEquals(Secret(clear).toString, "***")
    assertEquals(Secret(clear).value, clear)
  }

  test("the password does not leak through toString or productIterator") {
    assert(!config.toString.contains(clear))
    assert(!config.productIterator.mkString.contains(clear))
  }

  test("the password does not leak through BsonConverter.toBson") {
    assert(!BsonConverter.toBson(config).toString.contains(clear))
  }

  test("the password does not leak through CirceConverter.encodeAnyToJson") {
    assert(!CirceConverter.encodeAnyToJson(config).noSpaces.contains(clear))
  }

  test("clientSettings still authenticates with the real password") {
    val credential = config.clientSettings.getCredential
    assertEquals(credential.getPassword.toList, clear.toCharArray.toList)
  }

  test("a MongoConfig with a Secret survives Java serialization") {
    val bytes = new java.io.ByteArrayOutputStream()
    val out   = new java.io.ObjectOutputStream(bytes)
    out.writeObject(config)
    out.close()
    val in   = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray))
    val read = in.readObject().asInstanceOf[MongoConfig]
    assertEquals(read.password.map(_.value), Option(clear))
  }
}
