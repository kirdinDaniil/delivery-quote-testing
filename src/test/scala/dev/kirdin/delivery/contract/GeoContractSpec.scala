package dev.kirdin.delivery.contract

import cats.effect.IO
import dev.kirdin.delivery.domain.{Address, DeliveryZone}
import dev.kirdin.delivery.geo.{GeoContractBroken, GeoTimedOut, GeoUnreachable, HttpGeoClient}
import dev.kirdin.delivery.support.{GeoAnswer, GeoCall, GeoStub, IOTests, JsonText, Samples}
import io.circe.Json
import org.http4s.MediaType
import org.http4s.Method.POST
import org.http4s.client.Client
import org.http4s.implicits._
import org.http4s.Status
import org.scalatest.{Assertion, EitherValues}
import org.scalatest.matchers.should.Matchers
import org.scalatest.prop.TableDrivenPropertyChecks
import org.scalatest.wordspec.AnyWordSpec

import java.net.ConnectException
import scala.concurrent.duration._

/** Контракт взаимодействия с Geo Service: что сервис отправляет и какой ответ готов принять.
  *
  * Настоящие: клиент Geo Service и разбор ответа. Сам Geo Service заменён заглушкой, которая отвечает по сценарию.
  */
class GeoContractSpec extends AnyWordSpec with Matchers with IOTests with EitherValues with TableDrivenPropertyChecks {
  private val timeout = 200.millis

  /** Клиент спрашивает зону у заглушки. Ошибка возвращается значением: её тип проверяет тест. */
  private def zoneFrom(stub: GeoStub, address: Address = Address(Samples.address)): IO[Either[Throwable, DeliveryZone]] =
    HttpGeoClient[IO](stub.client, GeoStub.baseUri, timeout).classify(address).attempt

  /** Заглушка отвечает по сценарию; тест видит результат клиента и то, что заглушка получила. */
  private def exchange(
      answer: GeoAnswer,
      address: Address = Address(Samples.address)
  )(check: (Either[Throwable, DeliveryZone], List[GeoCall]) => Assertion): Assertion =
    GeoStub.make
      .flatMap { stub =>
        for {
          _     <- stub.replyWith(answer)
          zone  <- zoneFrom(stub, address)
          calls <- stub.received
        } yield check(zone, calls)
      }
      .runIO

  "The request to Geo Service" should {
    "contain the method, path, headers and delivery address, and nothing but the address in the body" in
      exchange(GeoAnswer.zone(DeliveryZone.Local)) { (_, calls) =>
        calls should have size 1
        val call = calls.head

        call.method shouldBe POST
        call.uri shouldBe uri"http://geo.test/v1/zones"
        call.contentType.map(_.mediaType) shouldBe Some(MediaType.application.json)
        call.accept.map(_.renderString) shouldBe Some("Accept: application/json")
        JsonText.json(call.body) shouldBe Json.obj("address" -> Json.fromString(Samples.address))
      }

    "pass the address as is: spaces, commas and non-Latin letters are not distorted" in {
      val address = Address("  Санкт-Петербург, наб. реки Карповки, д. 5/2  ")

      exchange(GeoAnswer.zone(DeliveryZone.Regional), address) { (result, calls) =>
        result.value shouldBe DeliveryZone.Regional
        JsonText.json(calls.head.body) shouldBe Json.obj("address" -> Json.fromString(address.value))
      }
    }

    "be sent anew on every call: the zone is not remembered between requests" in
      GeoStub.make
        .flatMap { stub =>
          for {
            _    <- stub.replyWith(GeoAnswer.zone(DeliveryZone.Local))
            _    <- zoneFrom(stub)
            _    <- zoneFrom(stub)
            calls <- stub.received
          } yield calls should have size 2
        }
        .runIO
  }

  "The response of Geo Service" should {
    "be parsed into the zone for each of the three zones" in {
      val zones = Table("зона", DeliveryZone.Local, DeliveryZone.Regional, DeliveryZone.Remote)

      forAll(zones) { zone =>
        exchange(GeoAnswer.zone(zone)) { (result, _) => result.value shouldBe zone }
      }
    }

    "allow fields missing from the contract: the service reads only the zone field" in
      exchange(GeoAnswer(body = """{"zone":"REGIONAL","requestId":"7f3a","cacheSeconds":30}""")) {
        (result, _) => result.value shouldBe DeliveryZone.Regional
      }
  }

  "A contract violation in the response" should {
    "lead to a contract error, not to a guessed zone" in {
      val violations = Table(
        ("случай", "ответ"),
        ("статус 400", GeoAnswer.status(Status.BadRequest, """{"error":"bad address"}""")),
        ("статус 500", GeoAnswer.status(Status.InternalServerError)),
        ("статус 204 без тела", GeoAnswer.status(Status.NoContent)),
        ("нет поля zone", GeoAnswer(body = """{"region":"LOCAL"}""")),
        ("пустой объект", GeoAnswer(body = "{}")),
        ("пустое тело", GeoAnswer(body = "")),
        ("зона не строка", GeoAnswer(body = """{"zone":1}""")),
        ("неизвестная зона", GeoAnswer(body = """{"zone":"MOSCOW"}""")),
        ("зона в нижнем регистре", GeoAnswer(body = """{"zone":"local"}""")),
        ("битый JSON", GeoAnswer(body = """{"zone":""")),
        ("массив вместо объекта", GeoAnswer(body = """[{"zone":"LOCAL"}]"""))
      )

      forAll(violations) { (_, answer) =>
        exchange(answer) { (result, _) => result.left.value shouldBe a[GeoContractBroken] }
      }
    }
  }

  "An unavailable Geo Service" should {
    "end with a timeout when no response arrives in time" in {
      val slow = GeoAnswer.zone(DeliveryZone.Local).copy(delay = 2.seconds)

      GeoStub.make
        .flatMap { stub =>
          for {
            _        <- stub.replyWith(slow)
            started  <- IO.monotonic
            zone     <- HttpGeoClient[IO](stub.client, GeoStub.baseUri, 100.millis).classify(Address(Samples.address)).attempt
            elapsed  <- IO.monotonic.map(_ - started)
          } yield (zone, elapsed)
        }
        .runIO match {
        case (zone, elapsed) =>
          zone.left.value shouldBe a[GeoTimedOut]
          elapsed should be < 1.second
      }
    }

    "end with an unreachable error when the connection is not established" in {
      val refused = Client[IO](_ => cats.effect.Resource.eval(IO.raiseError(new ConnectException("Connection refused"))))

      HttpGeoClient[IO](refused, GeoStub.baseUri, timeout)
        .classify(Address(Samples.address))
        .attempt
        .runIO
        .left
        .value shouldBe a[GeoUnreachable]
    }
  }
}
