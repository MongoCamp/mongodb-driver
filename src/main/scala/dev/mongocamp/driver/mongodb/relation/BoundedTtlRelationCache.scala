package dev.mongocamp.driver.mongodb.relation

import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Ticker
import java.util.concurrent.Executor
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import scala.concurrent.duration._

/** Thread-safe relation cache bounded by size (`maxEntries`) and time to live (`ttl`, counted from the write). */
class BoundedTtlRelationCache(
    maxEntries: Long = 1000,
    ttl: FiniteDuration = 5.minutes,
    ticker: Ticker = Ticker.systemTicker(),
    executor: Executor = ForkJoinPool.commonPool()
) extends RelationCaching {

  private val cache = Caffeine
    .newBuilder()
    .maximumSize(maxEntries)
    .expireAfterWrite(ttl.toNanos, TimeUnit.NANOSECONDS)
    .ticker(ticker)
    .executor(executor)
    .build[String, AnyRef]()

  override def addCachedValue(key: String, value: AnyRef): Unit =
    cache.put(key, value)

  override def getCachedValue[B <: AnyRef](key: String): B =
    getCachedValueOption[B](key).getOrElse(throw new NoSuchElementException("key not found: " + key))

  override def getCachedValueOption[B <: AnyRef](key: String): Option[B] =
    Option(cache.getIfPresent(key)).map(_.asInstanceOf[B])

  override def hasCachedValue(key: String): Boolean =
    cache.getIfPresent(key) != null

  override def removeCachedValue(key: String): Unit =
    cache.invalidate(key)

  /** Performs pending maintenance (evictions, expirations). */
  def cleanUp(): Unit = cache.cleanUp()

  def estimatedSize: Long = cache.estimatedSize()

}
