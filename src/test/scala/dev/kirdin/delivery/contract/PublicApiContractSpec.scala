package dev.kirdin.delivery.contract

import cats.effect.IO
import dev.kirdin.delivery.algebra.DeliveryQuotes
import dev.kirdin.delivery.api.DeliveryHttp
import dev.kirdin.delivery.domain._
import dev.kirdin.delivery.support.{Http, IOTests, JsonText, Reply, Samples}
import io.circe.Json
import org.http4s.Status
import org.scalatest.EitherValues
import org.scalatest.matchers.should.Matchers
import org.scalatest.prop.TableDrivenPropertyChecks
import org.scalatest.wordspec.AnyWordSpec

/** Входящий контракт публичного HTTP API: формат запроса и ответа для клиента сервиса.
  *
  * Настоящие: маршруты, разбор запроса и оформление ответа. Сервис расчёта заменён заглушкой с готовым результатом:
  * проверяется только то, как HTTP-слой оформляет результат, а не как он получен.
  */
class PublicApiContractSpec
    extends AnyWordSpec
    with Matchers
    with IOTests
    with EitherValues
    with TableDrivenPropertyChecks {

  private val orderId = OrderId(Samples.orderId)
  private val address = Address(Samples.address)
  private val offered = QuoteOutcome.Offered(DeliveryOffer(orderId, DeliveryZone.Local, 4, 300))

  private def clientOf(quotes: DeliveryQuotes[IO]) =
    Http.clientOf(DeliveryHttp.routes[IO](quotes).orNotFound)

  private def post(body: String, outcome: QuoteOutcome = offered): Reply =
    Http.postJson(clientOf(new ScriptedQuotes(outcome)), Http.quotesPath, body).runIO

  private def latest(stored: Option[StoredQuote]): Reply =
    Http.get(clientOf(new ScriptedQuotes(offered, stored)), Http.latestPath(Samples.orderId)).runIO

  "A successful calculation" should {
    "return 200 with exactly four fields: orderId, zone, weightKg, cost" in {
      val reply = post(Samples.validJson)

      reply.status shouldBe Status.Ok
      reply.json shouldBe JsonText.json("""{"orderId":"A-1","zone":"LOCAL","weightKg":4,"cost":300}""")
    }

    "pass the item category to the service: known ones are recognised, others count as missing" in {
      val categories = Table(
        ("категория в JSON", "категория в запросе"),
        ("STANDARD", Some(ItemCategory.Standard)),
        ("PICKUP_ONLY", Some(ItemCategory.PickupOnly)),
        ("HEAVY", None)
      )

      forAll(categories) { (code, category) =>
        val quotes = new ScriptedQuotes(offered)
        val reply = Http.postJson(clientOf(quotes), Http.quotesPath, Samples.json(category = code)).runIO

        reply.status shouldBe Status.Ok
        quotes.asked.runIO shouldBe List(
          QuoteRequest(orderId, address, List(SubmittedItem(Sku("SKU-1"), 1000, 4, category)))
        )
      }
    }
  }

  "A refusal" should {
    "be rendered as a {code, message} pair without cost, with the status depending on the reason" in {
      val refusals = Table(
        ("причина", "статус"),
        (RefusalReason.InvalidRequest, Status.BadRequest),
        (RefusalReason.WeightNotPositive, Status.UnprocessableEntity),
        (RefusalReason.WeightLimitExceeded, Status.UnprocessableEntity),
        (RefusalReason.PickupOnly, Status.UnprocessableEntity),
        (RefusalReason.GeoUnavailable, Status.BadGateway),
        (RefusalReason.GeoTimeout, Status.GatewayTimeout)
      )

      forAll(refusals) { (reason, status) =>
        val reply = post(Samples.validJson, QuoteOutcome.Refused(reason))

        withClue(s"причина ${reason.code}:") {
          reply.status shouldBe status
          reply.json shouldBe Json.obj(
            "code" -> Json.fromString(reason.code),
            "message" -> Json.fromString(reason.message)
          )
        }
      }
    }
  }

  "An unreadable request" should {
    "get 400 INVALID_REQUEST in the same format as the other refusals" in {
      val malformed = Table(
        ("случай", "тело"),
        ("битый JSON", "{"),
        ("пустое тело", ""),
        ("число вместо строки", """{"orderId":1,"address":"Москва","items":[]}"""),
        ("нет обязательного поля", """{"orderId":"A-1","address":"Москва"}"""),
        ("массив вместо объекта", "[]"),
        ("строка вместо объекта", """"abc"""")
      )

      forAll(malformed) { (name, body) =>
        val reply = post(body)

        withClue(s"случай: $name:") {
          reply.status shouldBe Status.BadRequest
          reply.json.asObject.map(_.keys.toList.sorted) shouldBe Some(List("code", "message"))
          reply.json.hcursor.get[String]("code") shouldBe Right("INVALID_REQUEST")
          reply.json.hcursor.get[String]("message").map(_.nonEmpty) shouldBe Right(true)
        }
      }
    }
  }

  "The latest quote of an order" should {
    "return 200 with the stored quote, where zone and reason are written as codes" in {
      val stored = StoredQuote(orderId, address, Some(DeliveryZone.Local), 4, 1000, Some(300), None, Samples.now)
      val reply = latest(Some(stored))

      reply.status shouldBe Status.Ok
      reply.json shouldBe JsonText.json(
        """{"orderId":"A-1","address":"Москва, Тверская 12","zone":"LOCAL","weightKg":4,""" +
          """"orderAmount":1000,"cost":300,"reason":null,"createdAt":"2026-12-09T12:00:00Z"}"""
      )
    }

    "return null where there is no zone, cost or reason" in {
      val stored = StoredQuote(orderId, address, None, 4, 1000, None, Some(RefusalReason.PickupOnly), Samples.now)
      val reply = latest(Some(stored))

      reply.json shouldBe JsonText.json(
        """{"orderId":"A-1","address":"Москва, Тверская 12","zone":null,"weightKg":4,""" +
          """"orderAmount":1000,"cost":null,"reason":"PICKUP_ONLY","createdAt":"2026-12-09T12:00:00Z"}"""
      )
    }

    "return 404 NOT_FOUND when there was no quote" in {
      val reply = latest(None)

      reply.status shouldBe Status.NotFound
      reply.json shouldBe JsonText.json("""{"code":"NOT_FOUND","message":"Расчёт для этого заказа не найден"}""")
    }
  }
}
