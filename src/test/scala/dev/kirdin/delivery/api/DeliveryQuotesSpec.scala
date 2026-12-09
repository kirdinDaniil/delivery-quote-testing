package dev.kirdin.delivery.api

import cats.Monad
import cats.Semigroup
import cats.effect.{IO, Ref}
import cats.effect.kernel.Clock
import cats.syntax.all._
import dev.kirdin.delivery.algebra.{DeliveryQuotes, GeoClient, QuoteStore}
import dev.kirdin.delivery.domain._
import dev.kirdin.delivery.geo.{GeoContractBroken, GeoTimedOut, GeoUnreachable}
import dev.kirdin.delivery.service.LiveDeliveryQuotes
import dev.kirdin.delivery.store.InMemoryQuoteStore
import dev.kirdin.delivery.support.{IOTests, Samples}
import org.scalatest.{Assertion, EitherValues, OptionValues}
import org.scalatest.matchers.should.Matchers
import org.scalatest.prop.TableDrivenPropertyChecks
import org.scalatest.wordspec.AnyWordSpec

import java.net.ConnectException
import java.time.Instant
import scala.concurrent.duration._

/** Свежий сервис для одного теста: операция расчёта с заглушкой Geo и её хранилищем. */
private[api] final case class Service(quotes: DeliveryQuotes[IO], geo: RecordingGeoClient, store: QuoteStore[IO])

/** Поведение публичной операции расчёта: результат и существенные побочные эффекты.
  *
  * Настоящие: проверка запроса, тариф, логика операции. Заменены: Geo Service (заглушка на уровне алгебры),
  * часы (фиксированный момент). Хранилище настоящее, но в памяти: побочные эффекты читаются через его же API.
  */
class DeliveryQuotesSpec
    extends AnyWordSpec
    with Matchers
    with IOTests
    with EitherValues
    with OptionValues
    with TableDrivenPropertyChecks {
  private implicit val clock: Clock[IO] = FixedClock[IO](Samples.now)

  private def service(geo: RecordingGeoClient)(check: Service => IO[Assertion]): Assertion =
    InMemoryQuoteStore[IO]
      .map(store => Service(LiveDeliveryQuotes[IO](geo, store), geo, store))
      .flatMap(check)
      .runIO

  private val valid = Samples.validRequest
  private val pickup = Samples.request(items = List(Samples.pickupOnly("SKU-1", 1000, 4)))

  "Calculating a delivery quote" should {
    "return an offer with the order, zone, weight and cost, and store it" in
      service(RecordingGeoClient.always(DeliveryZone.Local)) { s =>
        for {
          outcome <- s.quotes.calculate(valid)
          saved   <- s.store.findAll(OrderId(Samples.orderId))
          asked   <- s.geo.addresses
        } yield {
          outcome shouldBe offered(DeliveryZone.Local, weight = 4, cost = 300)
          saved shouldBe List(storedOffer(DeliveryZone.Local, weight = 4, amount = 1000, cost = 300))
          asked shouldBe List(Address(Samples.address))
        }
      }

    "charge by the tariff rules: free delivery from the threshold" in
      service(RecordingGeoClient.always(DeliveryZone.Local)) { s =>
        for {
          outcome <- s.quotes.calculate(Samples.request(items = List(Samples.standard("SKU-1", 5000, 12))))
        } yield outcome shouldBe offered(DeliveryZone.Local, weight = 12, cost = 0)
      }

    "pass the delivery address to Geo Service without surrounding spaces exactly once" in
      service(RecordingGeoClient.byAddress(Samples.address -> DeliveryZone.Remote)) { s =>
        for {
          outcome <- s.quotes.calculate(Samples.request(address = s"   ${Samples.address}   "))
          asked   <- s.geo.addresses
        } yield {
          outcome shouldBe offered(DeliveryZone.Remote, weight = 4, cost = 800)
          asked shouldBe List(Address(Samples.address))
        }
      }

    "refuse for reasons known before calling Geo Service, store the refusal and not call it" in {
      val reasons = Table(
        ("случай", "запрос", "причина"),
        ("пустой идентификатор заказа", Samples.request(orderId = ""), RefusalReason.InvalidRequest),
        ("нет позиций", Samples.request(items = Nil), RefusalReason.InvalidRequest),
        ("нулевой вес", Samples.request(items = List(Samples.standard("SKU-1", 1000, 0))), RefusalReason.WeightNotPositive),
        ("вес больше 30 кг", Samples.request(items = List(Samples.standard("SKU-1", 1000, 31))), RefusalReason.WeightLimitExceeded),
        ("товар только для самовывоза", pickup, RefusalReason.PickupOnly)
      )

      forAll(reasons) { (_, request, reason) =>
        service(RecordingGeoClient.always(DeliveryZone.Local)) { s =>
          for {
            outcome <- s.quotes.calculate(request)
            saved   <- s.store.findAll(request.orderId)
            asked   <- s.geo.addresses
          } yield {
            outcome shouldBe QuoteOutcome.Refused(reason)
            saved.map(_.reason) shouldBe List(Some(reason))
            saved.map(_.cost) shouldBe List(None)
            asked shouldBe empty
          }
        }
      }
    }

    "turn a Geo Service failure into a clear refusal and store it without zone and cost" in {
      val failures = Table(
        ("сбой", "причина отказа"),
        (GeoTimedOut("Geo Service не ответил за 5 секунд"), RefusalReason.GeoTimeout),
        (GeoContractBroken("Geo Service вернул статус 500"), RefusalReason.GeoUnavailable),
        (GeoUnreachable("Connection refused"), RefusalReason.GeoUnavailable),
        (new ConnectException("Connection refused"), RefusalReason.GeoUnavailable)
      )

      forAll(failures) { (failure, reason) =>
        service(RecordingGeoClient.failing(failure)) { s =>
          for {
            outcome <- s.quotes.calculate(valid)
            saved   <- s.store.findAll(OrderId(Samples.orderId))
          } yield {
            outcome shouldBe QuoteOutcome.Refused(reason)
            saved shouldBe List(storedRefusal(reason))
          }
        }
      }
    }

    "fail with an error instead of an offer or a refusal when the result cannot be stored" in {
      val broken = LiveDeliveryQuotes[IO](RecordingGeoClient.always(DeliveryZone.Local), UnavailableStore)

      broken.calculate(valid).attempt.runIO.left.value shouldBe an[IllegalStateException]
      broken.calculate(pickup).attempt.runIO.left.value shouldBe an[IllegalStateException]
    }
  }

  "The latest quote of an order" should {
    "return the latest quote of the order, not the first one" in
      service(geoByAddress) { s =>
        for {
          _      <- s.quotes.calculate(valid)
          _      <- s.quotes.calculate(pickup)
          _      <- s.quotes.calculate(Samples.request(address = "Санкт-Петербург, Невский 1"))
          latest <- s.quotes.latest(OrderId(Samples.orderId))
          all    <- s.store.findAll(OrderId(Samples.orderId))
        } yield {
          latest.value shouldBe storedOffer(
            DeliveryZone.Regional,
            weight = 4,
            amount = 1000,
            cost = 500,
            address = "Санкт-Петербург, Невский 1"
          )
          all.map(q => (q.cost, q.reason)) shouldBe List((Some(300), None), (None, Some(RefusalReason.PickupOnly)), (Some(500), None))
        }
      }

    "find the order by an identifier without surrounding spaces" in
      service(RecordingGeoClient.always(DeliveryZone.Local)) { s =>
        for {
          _      <- s.quotes.calculate(valid)
          latest <- s.quotes.latest(OrderId(s"  ${Samples.orderId}  "))
        } yield latest.value.cost.value shouldBe BigDecimal(300)
      }

    "not return the quote of another order" in
      service(RecordingGeoClient.always(DeliveryZone.Local)) { s =>
        for {
          _      <- s.quotes.calculate(valid)
          latest <- s.quotes.latest(OrderId("B-2"))
        } yield latest shouldBe None
      }
  }

  /** Разные зоны по адресу: порядок расчётов виден по зоне в сохранённых записях. */
  private def geoByAddress: RecordingGeoClient =
    RecordingGeoClient.byAddress(
      Samples.address -> DeliveryZone.Local,
      "Санкт-Петербург, Невский 1" -> DeliveryZone.Regional
    )

  private def offered(zone: DeliveryZone, weight: BigDecimal, cost: BigDecimal): QuoteOutcome =
    QuoteOutcome.Offered(DeliveryOffer(OrderId(Samples.orderId), zone, weight, cost))

  private def storedOffer(
      zone: DeliveryZone,
      weight: BigDecimal,
      amount: BigDecimal,
      cost: BigDecimal,
      address: String = Samples.address
  ): StoredQuote =
    StoredQuote(OrderId(Samples.orderId), Address(address), Some(zone), weight, amount, Some(cost), None, Samples.now)

  private def storedRefusal(reason: RefusalReason): StoredQuote =
    StoredQuote(OrderId(Samples.orderId), Address(Samples.address), None, 4, 1000, None, Some(reason), Samples.now)
}

/** Часы, которые всегда показывают один момент: результат не зависит от времени запуска теста. */
private object FixedClock {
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
private final class RecordingGeoClient(answer: Address => IO[DeliveryZone]) extends GeoClient[IO] {
  private val asked = Ref.unsafe[IO, List[Address]](Nil)

  def classify(address: Address): IO[DeliveryZone] =
    asked.update(_ :+ address) >> answer(address)

  def addresses: IO[List[Address]] = asked.get
}

private object RecordingGeoClient {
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
private object UnavailableStore extends QuoteStore[IO] {
  private val failure = new IllegalStateException("Хранилище недоступно")

  def save(quote: StoredQuote): IO[Unit] = IO.raiseError(failure)
  def findLatest(orderId: OrderId): IO[Option[StoredQuote]] = IO.raiseError(failure)
  def findAll(orderId: OrderId): IO[List[StoredQuote]] = IO.raiseError(failure)
}
