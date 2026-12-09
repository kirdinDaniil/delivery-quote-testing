package dev.kirdin.delivery.support

import cats.data.Kleisli
import cats.effect.{IO, Ref}
import cats.syntax.all._
import dev.kirdin.delivery.domain.DeliveryZone
import org.http4s.headers.{Accept, `Content-Type`}
import org.http4s.implicits._
import org.http4s.{HttpApp, MediaType, Method, Response, Status, Uri}
import org.http4s.client.Client

import scala.concurrent.duration._

/** Ответ заглушки Geo Service. Задаётся сценарием теста. */
final case class GeoAnswer(
    status: Status = Status.Ok,
    contentType: MediaType = MediaType.application.json,
    body: String = """{"zone":"LOCAL"}""",
    delay: FiniteDuration = Duration.Zero
)

object GeoAnswer {
  def zone(zone: DeliveryZone): GeoAnswer =
    GeoAnswer(body = s"""{"zone":"${zone.code}"}""")

  def status(status: Status, body: String = ""): GeoAnswer =
    GeoAnswer(status = status, contentType = MediaType.text.plain, body = body)
}

/** Запрос, который заглушка получила от сервиса. */
final case class GeoCall(
    method: Method,
    uri: Uri,
    contentType: Option[`Content-Type`],
    accept: Option[Accept],
    body: String
)

/** Заглушка внешнего Geo Service. Знаёт только формат взаимодействия, ничего не знает о внутренностях сервиса. */
final class GeoStub(answer: Ref[IO, GeoAnswer], calls: Ref[IO, List[GeoCall]]) {
  val httpApp: HttpApp[IO] = Kleisli { request =>
    for {
      body  <- request.as[String]
      _     <- calls.update(_ :+ GeoCall(request.method, request.uri, request.contentType, request.headers.get[Accept], body))
      reply <- answer.get
      _     <- IO.sleep(reply.delay)
    } yield Response[IO](reply.status).withEntity(reply.body).putHeaders(`Content-Type`(reply.contentType))
  }

  /** Клиент, который передаёт запросы заглушке через HTTP-стек, но без сокета. */
  def client: Client[IO] =
    Client.fromHttpApp(httpApp)

  def replyWith(next: GeoAnswer): IO[Unit] =
    answer.set(next)

  def received: IO[List[GeoCall]] =
    calls.get
}

object GeoStub {
  /** Адрес, по которому сервис знает Geo Service. */
  val baseUri: Uri = uri"http://geo.test"

  def make: IO[GeoStub] =
    (Ref.of[IO, GeoAnswer](GeoAnswer()), Ref.of[IO, List[GeoCall]](Nil)).mapN(new GeoStub(_, _))
}
