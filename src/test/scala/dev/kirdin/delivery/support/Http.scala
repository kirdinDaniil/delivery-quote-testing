package dev.kirdin.delivery.support

import cats.effect.{IO, Resource}
import io.circe.Json
import io.circe.parser.parse
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.headers.`Content-Type`
import org.http4s.implicits._
import org.http4s.{HttpApp, MediaType, Method, Request, Response, Status, Uri}

/** Ответ сервиса в том виде, в каком его видит клиент: статус и тело. */
final case class Reply(status: Status, body: String) {
  /** Тело как JSON. Если клиенту пришло не JSON, проверка падает здесь. */
  def json: Json =
    parse(body).fold(failure => throw new AssertionError(s"Тело ответа не JSON: $body", failure), identity)
}

object Reply {
  /** Читает ответ с любым статусом: статус и тело проверяются в самом тесте. */
  def of(response: Response[IO]): IO[Reply] =
    response.as[String].map(Reply(response.status, _))
}

/** Клиентские вызовы к публичному API. Тела запросов задаются текстом, чтобы тест не зависел от кодировщика сервиса. */
object Http {
  /** Путь операции расчёта без адреса сервиса: для клиента, который ходит в приложение напрямую, без сокета. */
  val quotesPath: Uri = uri"/api/v1/delivery/quotes"

  def latestPath(orderId: String): Uri = quotesPath / orderId

  /** Тот же путь по адресу настоящего сервера. */
  def quotes(service: Uri): Uri = service.resolve(quotesPath)

  def latest(service: Uri, orderId: String): Uri = service.resolve(latestPath(orderId))

  /** Клиент, который передаёт запросы прямо в приложение, без сокета. */
  def clientOf(app: HttpApp[IO]): Client[IO] =
    Client.fromHttpApp(app)

  /** Настоящий клиент для настоящего сервера. */
  def httpClient: Resource[IO, Client[IO]] =
    EmberClientBuilder.default[IO].build

  def postJson(client: Client[IO], uri: Uri, body: String): IO[Reply] =
    client.run(jsonRequest(Method.POST, uri, body)).use(Reply.of)

  def get(client: Client[IO], uri: Uri): IO[Reply] =
    client.run(Request[IO](Method.GET, uri)).use(Reply.of)

  private def jsonRequest(method: Method, uri: Uri, body: String): Request[IO] =
    Request[IO](method, uri).withEntity(body).putHeaders(`Content-Type`(MediaType.application.json))
}
