package dev.kirdin.delivery.system

import cats.effect.IO
import dev.kirdin.delivery.algebra.QuoteStore
import dev.kirdin.delivery.app.{AppConfig, DeliveryApp}
import dev.kirdin.delivery.domain._
import dev.kirdin.delivery.store.DoobieQuoteStore
import dev.kirdin.delivery.support.{EmbeddedDatabase, IOTests, Samples}
import org.http4s.implicits._
import org.scalatest.{Assertion, EitherValues, OptionValues}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.SQLException
import java.time.Instant
import scala.concurrent.duration._

/** Хранилище поверх настоящего PostgreSQL. Схему создаёт миграция сервиса, читают и пишут те же запросы doobie, что и в бою.
  *
  * Настоящие: PostgreSQL, миграция, хранилище. Заменено: ничего. Geo Service и HTTP в этом тесте не участвуют.
  */
class DoobieQuoteStoreSpec extends AnyWordSpec with Matchers with IOTests with EitherValues with OptionValues {
  private val database = EmbeddedDatabase.shared

  private val orderId = OrderId(Samples.orderId)
  private val address = Address(Samples.address)
  private val at = Instant.parse("2026-12-09T12:00:00.123456Z")

  /** Пустая база с миграцией сервиса и хранилище поверх неё. Каждый тест получает свою базу. */
  private def withStore(check: (QuoteStore[IO], String) => IO[Assertion]): Assertion = {
    val prepared = for {
      name <- database.freshDatabase()
      _    <- DeliveryApp.migrate(config(name))
    } yield DoobieQuoteStore[IO](DeliveryApp.transactor(config(name))) -> name

    prepared.flatMap(check.tupled).runIO
  }

  private def insertRow(zone: String, cost: String, reason: String): String =
    s"""INSERT INTO delivery_quote (order_id, address, zone, weight_kg, order_amount, cost, reason, created_at)
       |VALUES ('A-1', 'Москва, Тверская 12', $zone, 1.000, 100.00, $cost, $reason, now())
       |""".stripMargin

  "The quote store" should {
    "store an offer and return it as the latest quote of the order" in withStore { (store, name) =>
      for {
        _      <- store.save(offer(DeliveryZone.Local, weight = 4, amount = 1000, cost = 300))
        latest <- store.findLatest(orderId)
        rows   <- database.rows(name, "SELECT order_id, zone, weight_kg, order_amount, cost, reason FROM delivery_quote")
      } yield {
        latest.value shouldBe offer(DeliveryZone.Local, weight = 4, amount = 1000, cost = 300)
        rows shouldBe List(
          Map(
            "order_id" -> Some("A-1"),
            "zone" -> Some("LOCAL"),
            "weight_kg" -> Some("4.000"),
            "order_amount" -> Some("1000.00"),
            "cost" -> Some("300.00"),
            "reason" -> None
          )
        )
      }
    }

    "return the latest quote and give all quotes of the order in the order they were stored" in withStore { (store, _) =>
      val first = offer(DeliveryZone.Local, weight = 4, amount = 1000, cost = 300)
      val second = refusal(RefusalReason.PickupOnly)
      val third = offer(DeliveryZone.Regional, weight = 6, amount = 1000, cost = 550)

      for {
        _      <- store.save(first) >> store.save(second) >> store.save(third)
        latest <- store.findLatest(orderId)
        all    <- store.findAll(orderId)
      } yield {
        latest.value shouldBe third
        all shouldBe List(first, second, third)
      }
    }

    "not mix up orders" in withStore { (store, _) =>
      val mine = offer(DeliveryZone.Local, weight = 4, amount = 1000, cost = 300)
      val other = offer(DeliveryZone.Remote, weight = 2, amount = 100, cost = 800).copy(orderId = OrderId("B-2"))

      for {
        _        <- store.save(mine) >> store.save(other)
        myLatest <- store.findLatest(orderId)
        myAll    <- store.findAll(orderId)
        otherAll <- store.findAll(OrderId("B-2"))
      } yield {
        myLatest.value shouldBe mine
        myAll shouldBe List(mine)
        otherAll shouldBe List(other)
      }
    }

    "return None while the order has no quotes" in withStore { (store, _) =>
      store.findLatest(orderId).map(_ shouldBe None)
    }

    "store a refusal: no zone and no cost, the reason written as a code" in withStore { (store, name) =>
      for {
        _    <- store.save(refusal(RefusalReason.WeightLimitExceeded))
        read <- store.findLatest(orderId)
        rows <- database.rows(name, "SELECT zone, cost, reason FROM delivery_quote")
      } yield {
        read.value shouldBe refusal(RefusalReason.WeightLimitExceeded)
        rows shouldBe List(Map("zone" -> None, "cost" -> None, "reason" -> Some("WEIGHT_LIMIT_EXCEEDED")))
      }
    }

    "read numbers without trailing zeros and without loss" in withStore { (store, name) =>
      val quote = offer(DeliveryZone.Local, weight = BigDecimal("7.250"), amount = BigDecimal("1234.50"), cost = 0)

      for {
        _    <- store.save(quote)
        read <- store.findLatest(orderId)
        rows <- database.rows(name, "SELECT weight_kg, order_amount, cost FROM delivery_quote")
      } yield {
        read.value.weightKg shouldBe BigDecimal("7.25")
        read.value.orderAmount shouldBe BigDecimal("1234.5")
        read.value.cost.value shouldBe BigDecimal(0)
        rows shouldBe List(Map("weight_kg" -> Some("7.250"), "order_amount" -> Some("1234.50"), "cost" -> Some("0.00")))
      }
    }

    "keep weight to the gram and time to the microsecond" in withStore { (store, _) =>
      val precise = offer(DeliveryZone.Local, weight = BigDecimal("2.0004"), amount = 1000, cost = 300)

      for {
        _    <- store.save(precise)
        read <- store.findLatest(orderId)
      } yield {
        read.value.weightKg shouldBe BigDecimal(2)
        read.value.createdAt shouldBe at
      }
    }

    "treat an unknown zone code in the database as an error" in withStore { (store, name) =>
      for {
        _ <- database.execute(name, insertRow("'MOSCOW'", "100.00", "NULL"))
        outcome <- store.findLatest(orderId).attempt
      } yield outcome.left.value shouldBe an[IllegalStateException]
    }

    "treat an unknown reason code in the database as an error" in withStore { (store, name) =>
      for {
        _ <- database.execute(name, insertRow("NULL", "NULL", "'WHATEVER'"))
        outcome <- store.findLatest(orderId).attempt
      } yield outcome.left.value shouldBe an[IllegalStateException]
    }

    "reject a quote with both a cost and a refusal reason: the schema constraint" in withStore { (_, name) =>
      IO {
        an[SQLException] should be thrownBy database.execute(name, insertRow("'LOCAL'", "100.00", "'PICKUP_ONLY'")).runIO
        an[SQLException] should be thrownBy database.execute(name, insertRow("NULL", "NULL", "NULL")).runIO
      }
    }
  }

  private def config(name: String): AppConfig =
    AppConfig(
      port = 0,
      jdbcUrl = database.jdbcUrl(name),
      jdbcUser = database.user,
      jdbcPassword = database.password,
      geoBaseUri = uri"http://geo.invalid",
      geoTimeout = 1.second
    )

  private def offer(zone: DeliveryZone, weight: BigDecimal, amount: BigDecimal, cost: BigDecimal): StoredQuote =
    StoredQuote(orderId, address, Some(zone), weight, amount, Some(cost), None, at)

  private def refusal(reason: RefusalReason): StoredQuote =
    StoredQuote(orderId, address, None, 4, 1000, None, Some(reason), at)
}
