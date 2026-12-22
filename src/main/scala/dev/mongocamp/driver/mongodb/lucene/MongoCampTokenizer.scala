package dev.mongocamp.driver.mongodb.lucene

import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.Tokenizer

/** Lucene tokenizer that splits the input only at whitespace, so values like email addresses (`john.doe@example.com`) or dates with time zone offset
  * (`2014-04-19T22:44:27+02:00`) stay one token. It is the default tokenizer of [[MongoCampLuceneAnalyzer]].
  *
  *   - Leading and trailing single quotes are removed, so `'value'` is the token `value`. Single quotes inside a token are kept.
  *   - Tokens longer than `maxTokenLength` are split into chunks of `maxTokenLength` characters. A surrogate pair is never split: a chunk ends before the pair
  *     instead, so a token only exceeds `maxTokenLength` (by one character) when `maxTokenLength` is 1.
  *   - The offsets of a token point to its position in the input without the removed single quotes.
  *
  * Like every Lucene tokenizer an instance can only be used by one token stream at a time, use a new instance for each token stream.
  *
  * @param maxTokenLength
  *   the maximum number of characters of a token, longer tokens are split, must be greater than 0
  */
class MongoCampTokenizer(maxTokenLength: Int) extends Tokenizer {
  require(maxTokenLength > 0, s"maxTokenLength must be greater than 0 but was $maxTokenLength")

  private val termAttribute   = addAttribute(classOf[CharTermAttribute])
  private val offsetAttribute = addAttribute(classOf[OffsetAttribute])

  private val NoPendingChar = -2
  private val SingleQuote   = '\''

  private var pendingChar = NoPendingChar
  private var offset      = 0
  private var finalOffset = 0

  private def nextChar(): Int = {
    if (pendingChar != NoPendingChar) {
      val c = pendingChar
      pendingChar = NoPendingChar
      c
    }
    else {
      input.read()
    }
  }

  private def startsPairAtBorder(c: Int, termLength: Int): Boolean =
    Character.isHighSurrogate(c.toChar) && termLength > 0 && termLength == maxTokenLength - 1

  override def incrementToken(): Boolean = {
    clearAttributes()
    var tokenFound = false
    var endOfInput = false
    while (!tokenFound && !endOfInput) {
      var c = nextChar()
      while (c != -1 && Character.isWhitespace(c)) {
        offset += 1
        c = nextChar()
      }
      if (c == -1) {
        finalOffset = correctOffset(offset)
        endOfInput = true
      }
      else {
        val start = offset
        val term  = new java.lang.StringBuilder()
        while (c != -1 && !Character.isWhitespace(c) && term.length() < maxTokenLength && !startsPairAtBorder(c, term.length())) {
          term.append(c.toChar)
          offset += 1
          val appendedHighSurrogate = Character.isHighSurrogate(c.toChar)
          c = nextChar()
          // with maxTokenLength 1 the pair is emitted whole
          if (appendedHighSurrogate && term.length() >= maxTokenLength && c != -1 && Character.isLowSurrogate(c.toChar)) {
            term.append(c.toChar)
            offset += 1
            c = nextChar()
          }
        }
        pendingChar = c
        var termStart = 0
        var termEnd   = term.length()
        while (termStart < termEnd && term.charAt(termStart) == SingleQuote)
          termStart += 1
        while (termEnd > termStart && term.charAt(termEnd - 1) == SingleQuote)
          termEnd -= 1
        if (termStart < termEnd) {
          termAttribute.setEmpty().append(term, termStart, termEnd)
          offsetAttribute.setOffset(correctOffset(start + termStart), correctOffset(start + termEnd))
          tokenFound = true
        }
      }
    }
    tokenFound
  }

  override def end(): Unit = {
    super.end()
    offsetAttribute.setOffset(finalOffset, finalOffset)
  }

  override def reset(): Unit = {
    super.reset()
    pendingChar = NoPendingChar
    offset = 0
    finalOffset = 0
  }
}
