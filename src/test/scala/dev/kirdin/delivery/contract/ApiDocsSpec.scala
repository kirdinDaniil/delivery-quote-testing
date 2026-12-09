package dev.kirdin.delivery.contract

import cats.effect.IO
import dev.kirdin.delivery.api.DeliveryHttp
import dev.kirdin.delivery.domain.{DeliveryOffer, DeliveryZone, OrderId, QuoteOutcome}
import dev.kirdin.delivery.support.{Http, IOTests, JsonText, Samples}
import io.circe.Json
import org.http4s.Status
import org.http4s.headers.Location
import org.http4s.implicits._
import org.scalatest.EitherValues
import org.scalatest.matchers.should.Matchers
import org.scalatest.prop.TableDrivenPropertyChecks
import org.scalatest.wordspec.AnyWordSpec

/** Документация публичного API: документ OpenAPI собирается из настоящих описаний эндпоинтов, Swagger UI раздаёт
  * этот документ вместе со своими файлами.
  *
  * Настоящие: маршруты документации и генерация документа. Сервис расчёта заменён заглушкой, как в PublicApiContractSpec.
  */
class ApiDocsSpec
    extends AnyWordSpec
    with Matchers
    with IOTests
    with EitherValues
    with TableDrivenPropertyChecks {
  private val offered = QuoteOutcome.Offered(DeliveryOffer(OrderId(Samples.orderId), DeliveryZone.Local, 4, 300))
  private val client = Http.clientOf(DeliveryHttp.routes[IO](new ScriptedQuotes(offered)).orNotFound)

  private val quotes = "/api/v1/delivery/quotes"
  private val latest = s"$quotes/{orderId}"

  /** Документ OpenAPI так, как его отдаёт сервис. */
  private def document: Json = {
    val reply = Http.get(client, Http.docsPath / "docs.yaml").runIO

    reply.status shouldBe Status.Ok
    JsonText.yaml(reply.body)
  }

  /** Значение по цепочке полей документа. */
  private def at(json: Json, fields: String*): Json =
    fields.foldLeft(json)((nested, field) => nested.hcursor.get[Json](field).value)

  /** Объект документа как карта: поля и их значения. */
  private def fieldsOf(json: Json): Map[String, Json] =
    json.asObject.map(_.toMap).getOrElse(fail(s"В документе ожидался объект, а пришло: $json"))

  /** Операция документа: по пути и методу. */
  private def operation(document: Json, path: String, method: String): Json =
    at(document, "paths", path, method)

  /** Статусы, которыми операция отвечает. */
  private def statusCodes(document: Json, path: String, method: String): Set[String] =
    fieldsOf(at(operation(document, path, method), "responses")).keys.toSet

  /** Текст, которым документ объясняет ответ со статусом. */
  private def description(document: Json, path: String, method: String, status: String): String =
    at(document, "paths", path, method, "responses", status).hcursor.get[String]("description").value

  /** Имя схемы тела ответа: под ним схема вынесена в components документа. */
  private def schemaName(document: Json, path: String, method: String, status: String): String =
    at(document, "paths", path, method, "responses", status, "content", "application/json", "schema")
      .hcursor
      .get[String]("$ref")
      .value
      .stripPrefix("#/components/schemas/")

  private def schema(document: Json, name: String): Json =
    at(document, "components", "schemas", name)

  private def required(document: Json, name: String): Set[String] =
    schema(document, name).hcursor.get[Set[String]]("required").value

  "The OpenAPI document" should {
    "list both operations with their methods" in {
      val paths = fieldsOf(at(document, "paths"))

      paths.keys.toSet shouldBe Set(quotes, latest)
      fieldsOf(paths(quotes)).keys.toSet shouldBe Set("post")
      fieldsOf(paths(latest)).keys.toSet shouldBe Set("get")
    }

    "describe every answer of an operation by its status and with a text" in {
      val document = this.document
      val answers = Table(
        ("path", "method", "statuses"),
        (quotes, "post", Set("200", "400", "422", "502", "504")),
        (latest, "get", Set("200", "404"))
      )

      forAll(answers) { (path, method, statuses) =>
        val codes = statusCodes(document, path, method)

        codes shouldBe statuses
        codes.foreach(status => withClue(s"$method $path $status:") {
          description(document, path, method, status) should not be empty
        })
      }
    }

    "describe each refusal by its status, its reason codes and the fields code and message" in {
      val document = this.document
      val refusals = Table(
        ("path", "method", "status", "schema", "codes"),
        (quotes, "post", "400", "BadRequestError", "INVALID_REQUEST"),
        (quotes, "post", "422", "UnprocessableError", "WEIGHT_NOT_POSITIVE WEIGHT_LIMIT_EXCEEDED PICKUP_ONLY"),
        (quotes, "post", "502", "BadGatewayError", "GEO_UNAVAILABLE"),
        (quotes, "post", "504", "GatewayTimeoutError", "GEO_TIMEOUT"),
        (latest, "get", "404", "NotFoundError", "NOT_FOUND")
      )

      forAll(refusals) { (path, method, status, name, codes) =>
        withClue(s"$method $path $status:") {
          schemaName(document, path, method, status) shouldBe name
          codes.split(" ").foreach(code => description(document, path, method, status) should include(code))
          fieldsOf(at(schema(document, name), "properties")).keys.toSet shouldBe Set("code", "message")
          required(document, name) shouldBe Set("code", "message")
        }
      }
    }

    "describe the request of the calculation and the stored quote field by field" in {
      val document = this.document

      at(document, "paths", quotes, "post", "requestBody", "content", "application/json", "schema")
        .hcursor
        .get[String]("$ref")
        .value shouldBe "#/components/schemas/QuoteRequestDto"
      at(schema(document, "QuoteRequestDto"), "properties", "items", "items")
        .hcursor
        .get[String]("$ref")
        .value shouldBe "#/components/schemas/ItemDto"
      schemaName(document, quotes, "post", "200") shouldBe "OfferDto"
      schemaName(document, latest, "get", "200") shouldBe "StoredQuoteDto"

      required(document, "QuoteRequestDto") shouldBe Set("orderId", "address", "items")
      required(document, "ItemDto") shouldBe Set("sku", "price", "weightKg", "category")
      required(document, "OfferDto") shouldBe Set("orderId", "zone", "weightKg", "cost")
      required(document, "StoredQuoteDto") shouldBe Set("orderId", "address", "weightKg", "orderAmount", "createdAt")
    }
  }

  "Swagger UI" should {
    "be served at /docs/ together with its files and point at the document" in {
      val page = Http.get(client, uri"/docs/").runIO
      val initializer = Http.get(client, uri"/docs/swagger-initializer.js").runIO
      val script = Http.get(client, uri"/docs/swagger-ui-bundle.js").runIO

      page.status shouldBe Status.Ok
      page.body should include("swagger-initializer.js")
      initializer.status shouldBe Status.Ok
      initializer.body should include("docs.yaml")
      script.status shouldBe Status.Ok
    }

    "open when /docs is requested without the trailing slash" in {
      val reply = Http.get(client, uri"/docs").runIO

      (300 to 399) should contain(reply.status.code)
      reply.headers.get[Location].map(_.uri) shouldBe Some(uri"./docs/")
    }
  }
}
