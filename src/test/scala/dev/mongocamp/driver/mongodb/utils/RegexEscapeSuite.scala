package dev.mongocamp.driver.mongodb.utils

class RegexEscapeSuite extends munit.FunSuite {

  test("literal escapes every regex metacharacter") {
    RegexEscape.MetaChars.foreach {
      c =>
        assertEquals(RegexEscape.literal(c), s"\\$c")
    }
    assertEquals(RegexEscape.literal("a.b(c)|d"), "a\\.b\\(c\\)\\|d")
  }

  test("literal keeps ordinary characters") {
    assertEquals(RegexEscape.literal("Massey Sears_1%'"), "Massey Sears_1%'")
  }

  test("escaped literal matches only itself") {
    val value = "a.b*c(d)[e]"
    assert(value.matches(RegexEscape.literal(value)))
    assert(!"axb*c(d)[e]".matches(RegexEscape.literal(value)))
  }
}
