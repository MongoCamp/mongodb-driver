package dev.mongocamp.driver.mongodb.gridfs

import com.typesafe.scalalogging.LazyLogging
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription

case class GridFSStreamObservable(inputStream: InputStream, bufferSize: Int = 1024 * 64) extends Observable[ByteBuffer] with LazyLogging {
  val isPublishing = new AtomicBoolean(false)
  private val finished = new AtomicBoolean(false)

  @deprecated("no longer used, every emission gets its own buffer", "3.3.6")
  lazy val buffer: Array[Byte] = new Array[Byte](bufferSize)

  override def subscribe(subscriber: Observer[_ >: ByteBuffer]): Unit = {
    isPublishing.set(true)
    subscriber.onSubscribe(GridFSSubscription(subscriber))
  }

  case class GridFSSubscription(subscriber: Observer[_ >: ByteBuffer]) extends Subscription {

    private def closeQuietly(): Unit =
      try inputStream.close()
      catch {
        case e: Exception => logger.warn(e.getMessage, e)
      }

    override def request(n: Long): Unit = {
      var remaining = n
      while (remaining > 0 && isPublishing.get() && !finished.get()) {
        remaining -= 1
        try {
          // a fresh array per emission: consumers may process the buffer asynchronously
          val chunk = new Array[Byte](bufferSize)
          val len   = inputStream.read(chunk)
          if (len >= 0 && isPublishing.get()) {
            subscriber.onNext(ByteBuffer.wrap(chunk, 0, len))
          }
          else if (len < 0) {
            if (finished.compareAndSet(false, true)) {
              closeQuietly()
              subscriber.onComplete()
            }
          }
        }
        catch {
          case e: InterruptedException =>
            Thread.currentThread.interrupt()
            fail(e)
          case t: Throwable =>
            fail(t)
        }
      }
    }

    private def fail(t: Throwable): Unit =
      if (finished.compareAndSet(false, true)) {
        closeQuietly()
        logger.error(t.getMessage, t)
        subscriber.onError(t)
      }

    override def unsubscribe(): Unit =
      if (isPublishing.getAndSet(false)) {
        finished.set(true)
        closeQuietly()
      }

    override def isUnsubscribed: Boolean = !isPublishing.get()
  }
}

object GridFSStreamObservable {

  /** Creates an observable that opens its stream not before the first read, so an unused or immediately cancelled observable never holds a file handle. */
  def apply(open: () => InputStream, bufferSize: Int): GridFSStreamObservable =
    new GridFSStreamObservable(new LazyInputStream(open), bufferSize)

  private class LazyInputStream(open: () => InputStream) extends InputStream {
    private var underlying: Option[InputStream] = None
    private var closed                          = false

    private def stream: InputStream = synchronized {
      if (closed) throw new java.io.IOException("Stream closed")
      underlying match {
        case Some(s) => s
        case None =>
          val s = open()
          underlying = Some(s)
          s
      }
    }

    override def read(): Int = stream.read()

    override def read(b: Array[Byte], off: Int, len: Int): Int = stream.read(b, off, len)

    override def available(): Int = stream.available()

    override def close(): Unit = synchronized {
      closed = true
      underlying.foreach(_.close())
    }
  }
}
