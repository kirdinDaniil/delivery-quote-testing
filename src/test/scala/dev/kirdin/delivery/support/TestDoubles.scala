package dev.kirdin.delivery.support

import cats.Monad
import cats.Semigroup
import cats.effect.kernel.Clock
import cats.effect.{IO, Ref}
import cats.syntax.all._
import dev.kirdin.delivery.algebra.{GeoClient, QuoteStore}
import dev.kirdin.delivery.domain.{Address, DeliveryZone, OrderId, StoredQuote}

import java.time.Instant
import scala.concurrent.duration._

/** Часы, которые всегда показывают один момент: результат не зависит от времени запуска теста. */
object FixedClock {
  def apply[F[_]: Monad](instant: Instant): Clock[F] = {
    val sinceEpoch = instant.toEpochMilli.millis

    new Clock[F] {
      val applicative = Monad[F]
      val monad = Monad[F]
      val semigroup = Semigroup.instance[F[FiniteDuration]]((left, right) => (left, right).mapN(_ + _))
      val realTime = sinceEpoch.pure[F]
      val monotonic = sinceEpoch.pure[F]
    }
  }
}

/** Заглушка Geo Service на уровне алгебры: отвечает по сценарию и запоминает, о каких адресах спрашивали. */
final class RecordingGeoClient(answer: Address => IO[DeliveryZone]) extends GeoClient[IO] {
  private val asked = Ref.unsafe[IO, List[Address]](Nil)

  def classify(address: Address): IO[DeliveryZone] =
    asked.update(_ :+ address) >> answer(address)

  def addresses: IO[List[Address]] = asked.get
}

object RecordingGeoClient {
  def always(zone: DeliveryZone): RecordingGeoClient =
    new RecordingGeoClient(_ => IO.pure(zone))

  def failing(failure: Throwable): RecordingGeoClient =
    new RecordingGeoClient(_ => IO.raiseError(failure))

  /** Ответ по адресу. Адрес, для которого сценарий не задан, считается ошибкой теста. */
  def byAddress(zones: (String, DeliveryZone)*): RecordingGeoClient = {
    val scripted = zones.toMap

    new RecordingGeoClient(address =>
      scripted
        .get(address.value)
        .liftTo[IO](new IllegalStateException(s"В сценарии нет адреса: ${address.value}"))
    )
  }
}

/** Хранилище, которое недоступно. Проверяет, что сервис не выдаёт предложение, не сохранив его. */
object UnavailableStore extends QuoteStore[IO] {
  private val failure = new IllegalStateException("Хранилище недоступно")

  def save(quote: StoredQuote): IO[Unit] = IO.raiseError(failure)
  def findLatest(orderId: OrderId): IO[Option[StoredQuote]] = IO.raiseError(failure)
  def findAll(orderId: OrderId): IO[List[StoredQuote]] = IO.raiseError(failure)
}
