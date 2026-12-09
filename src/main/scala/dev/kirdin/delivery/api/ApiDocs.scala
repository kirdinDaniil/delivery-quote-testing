package dev.kirdin.delivery.api

import cats.effect.Async
import org.http4s.HttpRoutes
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.http4s.Http4sServerInterpreter
import sttp.tapir.swagger.bundle.SwaggerInterpreter

object ApiDocs {
  val title: String = "Сервис расчёта стоимости доставки"
  val version: String = "1.0"

  def serverEndpoints[F[_]]: List[ServerEndpoint[Any, F]] =
    SwaggerInterpreter().fromEndpoints[F](List(Endpoints.calculate, Endpoints.latest), title, version)

  def routes[F[_]: Async]: HttpRoutes[F] =
    Http4sServerInterpreter[F]().toRoutes(serverEndpoints[F])
}
