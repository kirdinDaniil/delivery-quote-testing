package dev.kirdin.delivery.system

import cats.effect.{IO, Resource}
import cats.syntax.all._
import com.comcast.ip4s._
import dev.kirdin.delivery.app.{AppConfig, DeliveryApp}
import dev.kirdin.delivery.domain.{DeliveryZone, RefusalReason}
import dev.kirdin.delivery.support.{EmbeddedDatabase, GeoAnswer, GeoStub, Http, IOTests, JsonText, Reply, Samples}
import io.circe.Json
import org.http4s.Status
import org.http4s.Uri
import org.http4s.client.Client
import org.http4s.ember.server.EmberServerBuilder
import org.http4s.implicits._
import org.scalatest.matchers.should.Matchers
import org.scalatest.prop.TableDrivenPropertyChecks
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.{Assertion, OptionValues}

import java.net.ServerSocket
import scala.concurrent.duration._

/** Работающая система: адрес сервиса, клиент к нему, заглушка Geo Service и имя базы. */
private[system] final case class Running(app: Uri, client: Client[IO], geo: GeoStub, database: String)

/** Собранная система: настоящий HTTP-сервер, настоящая логика, настоящий PostgreSQL.
  *
  * Настоящие: всё, кроме Geo Service. Его заменяет заглушка, поднятая другим HTTP-сервером: сервис ходит в неё
  * настоящим клиентом. База у каждого сценария своя и пустая, схему в ней создаёт миграция сервиса.
  */
class DeliverySystemSpec
    extends AnyWordSpec
    with Matchers
    with IOTests
    with OptionValues
    with TableDrivenPropertyChecks {
  private val database = EmbeddedDatabase.shared

  private val pickupJson = Samples.json(category = "PICKUP_ONLY")
  private val heavyJson = Samples.json(weightKg = 31)

  /** Таймаут Geo Service в тестах короче боевого: сценарий таймаута не заставляет ждать. */
  private val shortTimeout = 300.millis

  private def config(name: String, geoBaseUri: Uri, geoTimeout: FiniteDuration): AppConfig =
    AppConfig(
      port = 0,
      jdbcUrl = database.jdbcUrl(name),
      jdbcUser = database.user,
      jdbcPassword = database.password,
      geoBaseUri = geoBaseUri,
      geoTimeout = geoTimeout
    )

  /** Сборка та же, что в Main: миграция, хранилище, клиент Geo Service, HTTP-сервер. Порт сервис выбирает сам. */
  private def start(
      database: String,
      geo: GeoStub,
      geoUri: Uri,
      geoTimeout: FiniteDuration
  ): Resource[IO, Running] =
    for {
      app    <- DeliveryApp.serve(config(database, geoUri, geoTimeout))
      client <- Http.httpClient
    } yield Running(Uri.unsafeFromString(s"http://127.0.0.1:${app.address.getPort}"), client, geo, database)

  /** Система на пустой базе. Geo Service либо отвечает сценарием заглушки, либо его нет по адресу. */
  private def withSystem(
      answer: Option[GeoAnswer],
      geoTimeout: FiniteDuration = shortTimeout
  )(check: Running => IO[Assertion]): Assertion = {
    val running =
      for {
        name   <- Resource.eval(database.freshDatabase())
        geo    <- Resource.eval(GeoStub.make)
        geoUri <- answer.fold(absentGeo)(served(geo, _))
        system <- start(name, geo, geoUri, geoTimeout)
      } yield system

    running.use(check).runIO
  }

  /** Заглушка Geo Service, поднятая как настоящий HTTP-сервер на случайном порту. */
  private def served(geo: GeoStub, answer: GeoAnswer): Resource[IO, Uri] =
    Resource.eval(geo.replyWith(answer)) *>
      EmberServerBuilder
        .default[IO]
        .withPort(port"0")
        .withHttpApp(geo.httpApp)
        .withShutdownTimeout(1.second)
        .build
        .map(server => Uri.unsafeFromString(s"http://127.0.0.1:${server.address.getPort}"))

  /** Адрес Geo Service, которого нет: порт только что освобождён, соединение будет отклонено. */
  private def absentGeo: Resource[IO, Uri] =
    Resource.eval {
      IO.blocking {
        val probe = new ServerSocket(0)
        val freed = probe.getLocalPort
        probe.close()
        Uri.unsafeFromString(s"http://127.0.0.1:$freed")
      }
    }

  private def calculate(s: Running, body: String): IO[Reply] =
    Http.postJson(s.client, Http.quotes(s.app), body)

  private def latestOf(s: Running, orderId: String = Samples.orderId): IO[Reply] =
    Http.get(s.client, Http.latest(s.app, orderId))

  /** Что лежит в базе, глазами JDBC: минуя код сервиса. */
  private def stored(s: Running, columns: String): IO[List[Map[String, Option[String]]]] =
    database.rows(s.database, s"SELECT $columns FROM delivery_quote ORDER BY id")

  "Calculating a delivery quote in the assembled system" should {
    "return an offer to the client, store it in the database and pass the address to Geo Service" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Local))) { s =>
        for {
          reply <- calculate(s, Samples.validJson)
          rows  <- stored(s, "order_id, zone, weight_kg, order_amount, cost, reason")
          fresh <- database.rows(
            s.database,
            "SELECT count(*) AS fresh FROM delivery_quote WHERE created_at BETWEEN now() - interval '5 seconds' AND now()"
          )
          calls <- s.geo.received
        } yield {
          reply.status shouldBe Status.Ok
          reply.json shouldBe JsonText.json("""{"orderId":"A-1","zone":"LOCAL","weightKg":4,"cost":300}""")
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
          fresh shouldBe List(Map("fresh" -> Some("1")))
          calls.map(call => JsonText.json(call.body)) shouldBe List(
            Json.obj("address" -> Json.fromString(Samples.address))
          )
        }
      }

    "charge by the zone returned by Geo Service over real HTTP" in {
      val tariffs = Table(
        ("зона", "стоимость"),
        (DeliveryZone.Local, "300"),
        (DeliveryZone.Regional, "500"),
        (DeliveryZone.Remote, "800")
      )

      forAll(tariffs) { (zone, cost) =>
        withSystem(Some(GeoAnswer.zone(zone))) { s =>
          for {
            reply <- calculate(s, Samples.validJson)
            rows  <- stored(s, "zone, cost")
          } yield {
            reply.json shouldBe JsonText.json(s"""{"orderId":"A-1","zone":"${zone.code}","weightKg":4,"cost":$cost}""")
            rows shouldBe List(Map("zone" -> Some(zone.code), "cost" -> Some(s"$cost.00")))
          }
        }
      }
    }

    "make delivery free from the threshold and store a zero cost" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Local))) { s =>
        for {
          reply <- calculate(s, Samples.json(price = 5000, weightKg = 12))
          rows  <- stored(s, "weight_kg, order_amount, cost")
        } yield {
          reply.json shouldBe JsonText.json("""{"orderId":"A-1","zone":"LOCAL","weightKg":12,"cost":0}""")
          rows shouldBe List(Map("weight_kg" -> Some("12.000"), "order_amount" -> Some("5000.00"), "cost" -> Some("0.00")))
        }
      }

    "refuse a pickup-only item: the client gets 422, the refusal is stored without cost" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Local))) { s =>
        for {
          reply <- calculate(s, pickupJson)
          rows  <- stored(s, "zone, cost, reason")
          calls <- s.geo.received
        } yield {
          reply.status shouldBe Status.UnprocessableEntity
          reply.json shouldBe refusalJson(RefusalReason.PickupOnly)
          rows shouldBe List(Map("zone" -> None, "cost" -> None, "reason" -> Some("PICKUP_ONLY")))
          calls shouldBe empty
        }
      }

    "refuse by weight and store the refusal without calling Geo Service" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Local))) { s =>
        for {
          reply <- calculate(s, heavyJson)
          rows  <- stored(s, "weight_kg, cost, reason")
          calls <- s.geo.received
        } yield {
          reply.status shouldBe Status.UnprocessableEntity
          reply.json shouldBe refusalJson(RefusalReason.WeightLimitExceeded)
          rows shouldBe List(Map("weight_kg" -> Some("31.000"), "cost" -> None, "reason" -> Some("WEIGHT_LIMIT_EXCEEDED")))
          calls shouldBe empty
        }
      }

    "answer 400 INVALID_REQUEST and store the refusal when the request has an empty order identifier" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Local))) { s =>
        for {
          reply <- calculate(s, Samples.json(orderId = ""))
          rows  <- stored(s, "order_id, cost, reason")
        } yield {
          reply.status shouldBe Status.BadRequest
          reply.json shouldBe refusalJson(RefusalReason.InvalidRequest)
          rows shouldBe List(Map("order_id" -> Some(""), "cost" -> None, "reason" -> Some("INVALID_REQUEST")))
        }
      }

    "return the latest quote of the order, not the first one, and not find another order" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Regional))) { s =>
        val other = "Санкт-Петербург, Невский 1"

        for {
          _       <- calculate(s, Samples.validJson)
          _       <- calculate(s, pickupJson)
          _       <- calculate(s, Samples.json(address = other))
          reply   <- latestOf(s)
          rows    <- stored(s, "address, cost, reason")
          missing <- latestOf(s, "B-2")
        } yield {
          reply.status shouldBe Status.Ok
          reply.json.asObject.value.filterKeys(_ != "createdAt") shouldBe JsonText
            .json(s"""{"orderId":"A-1","address":"$other","zone":"REGIONAL","weightKg":4,"orderAmount":1000,""" +
              """"cost":500,"reason":null}""")
            .asObject
            .value
          rows shouldBe List(
            Map("address" -> Some(Samples.address), "cost" -> Some("500.00"), "reason" -> None),
            Map("address" -> Some(Samples.address), "cost" -> None, "reason" -> Some("PICKUP_ONLY")),
            Map("address" -> Some(other), "cost" -> Some("500.00"), "reason" -> None)
          )
          missing.status shouldBe Status.NotFound
          missing.json shouldBe JsonText.json("""{"code":"NOT_FOUND","message":"Расчёт для этого заказа не найден"}""")
        }
      }

    "answer 504 GEO_TIMEOUT when Geo Service stays silent longer than allowed" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Local).copy(delay = 2.seconds))) { s =>
        for {
          started <- IO.monotonic
          reply   <- calculate(s, Samples.validJson)
          elapsed <- IO.monotonic.map(_ - started)
          rows    <- stored(s, "zone, cost, reason")
        } yield {
          reply.status shouldBe Status.GatewayTimeout
          reply.json shouldBe refusalJson(RefusalReason.GeoTimeout)
          elapsed should be < 2.seconds
          rows shouldBe List(Map("zone" -> None, "cost" -> None, "reason" -> Some("GEO_TIMEOUT")))
        }
      }

    "answer 502 GEO_UNAVAILABLE when Geo Service is unavailable" in
      // HTTP-клиент повторяет попытку соединения около двух секунд. Таймаут взят боевой, чтобы он успел отказаться сам.
      withSystem(None, geoTimeout = 5.seconds) { s =>
        for {
          started <- IO.monotonic
          reply   <- calculate(s, Samples.validJson)
          elapsed <- IO.monotonic.map(_ - started)
          rows    <- stored(s, "zone, cost, reason")
        } yield {
          reply.status shouldBe Status.BadGateway
          elapsed should be < 5.seconds
          reply.json shouldBe refusalJson(RefusalReason.GeoUnavailable)
          rows shouldBe List(Map("zone" -> None, "cost" -> None, "reason" -> Some("GEO_UNAVAILABLE")))
        }
      }

    "survive a service restart: the new instance reads what the old one stored" in {
      val prepared =
        for {
          name   <- Resource.eval(database.freshDatabase())
          geo    <- Resource.eval(GeoStub.make)
          geoUri <- served(geo, GeoAnswer.zone(DeliveryZone.Local))
        } yield (name, geo, geoUri)

      prepared.use { case (name, geo, geoUri) =>
        for {
          _     <- start(name, geo, geoUri, shortTimeout).use(calculate(_, Samples.validJson))
          reply <- start(name, geo, geoUri, shortTimeout).use(latestOf(_))
        } yield {
          reply.status shouldBe Status.Ok
          reply.json.asObject.value.filterKeys(_ != "createdAt") shouldBe JsonText
            .json("""{"orderId":"A-1","address":"Москва, Тверская 12","zone":"LOCAL","weightKg":4,""" +
              """"orderAmount":1000,"cost":300,"reason":null}""")
            .asObject
            .value
        }
      }.runIO
    }

    "not lose or mix up parallel calculations of different orders" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Remote))) { s =>
        val orders = (1 to 20).toList.map(i => Samples.json(orderId = s"A-$i"))

        for {
          replies <- IO.parTraverseN(orders.size)(orders)(calculate(s, _))
          rows    <- database.rows(s.database, "SELECT count(DISTINCT order_id) AS orders, count(*) AS quotes FROM delivery_quote")
          costs   <- database.rows(s.database, "SELECT DISTINCT cost FROM delivery_quote")
        } yield {
          replies.map(_.status) shouldBe List.fill(orders.size)(Status.Ok)
          replies.map(_.json.hcursor.get[String]("orderId")).toList shouldBe orders.indices.map(i => Right(s"A-${i + 1}"))
          rows shouldBe List(Map("orders" -> Some("20"), "quotes" -> Some("20")))
          costs shouldBe List(Map("cost" -> Some("800.00")))
        }
      }

    "serve the API documentation together with the service" in
      withSystem(Some(GeoAnswer.zone(DeliveryZone.Local))) { s =>
        for {
          document <- Http.get(s.client, s.app.resolve(uri"/docs/docs.yaml"))
          page     <- Http.get(s.client, s.app.resolve(uri"/docs/"))
        } yield {
          document.status shouldBe Status.Ok
          val paths = JsonText.yaml(document.body).hcursor.downField("paths").keys.getOrElse(Nil).toSet
          paths shouldBe Set("/api/v1/delivery/quotes", "/api/v1/delivery/quotes/{orderId}")
          page.status shouldBe Status.Ok
          page.body should include("swagger-initializer.js")
        }
      }
  }

  private def refusalJson(reason: RefusalReason): Json =
    Json.obj("code" -> Json.fromString(reason.code), "message" -> Json.fromString(reason.message))
}
