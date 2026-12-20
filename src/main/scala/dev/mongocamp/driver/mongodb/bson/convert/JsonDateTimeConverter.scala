package dev.mongocamp.driver.mongodb.bson.convert

import com.typesafe.scalalogging.LazyLogging
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.TimeZone
import org.bson.json.Converter
import org.bson.json.StrictJsonWriter

object JsonDateTimeConverter {
  val Converter = new JsonDateTimeConverter

  val UTC: TimeZone = TimeZone.getTimeZone("UTC")

  /** Thread safe formatter used by `new JsonDateTimeConverter()`: `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'` in UTC. */
  val Formatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

  @deprecated("SimpleDateFormat is not thread safe and has no milliseconds, use JsonDateTimeConverter.Formatter", "4.0.0")
  val DateFormat: SimpleDateFormat = {
    val f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'")
    f.setTimeZone(UTC)
    f
  }
}

class JsonDateTimeConverter private (dateFormat: Option[DateFormat]) extends Converter[java.lang.Long] with LazyLogging {

  def this() = this(None)

  @deprecated("use new JsonDateTimeConverter(), which formats thread safe with milliseconds", "4.0.0")
  def this(dateFormat: DateFormat) = this(Some(dateFormat))

  override def convert(value: java.lang.Long, writer: StrictJsonWriter): Unit =
    dateFormat match {
      case None         => writer.writeString(JsonDateTimeConverter.Formatter.format(Instant.ofEpochMilli(value)))
      case Some(format) =>
        try {
          val s = format.synchronized(format.format(new Date(value)))
          writer.writeString(s)
        }
        catch {
          case e: Exception =>
            logger.warn(String.format("Failed to convert value %d to JSON date, writing epoch millis", value), e)
            writer.writeNumber(value.toString)
        }
    }
}
