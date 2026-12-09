package dev.kirdin.delivery.api

import cats.effect.Async
import dev.kirdin.delivery.algebra.DeliveryQuotes
import org.http4s.HttpRoutes

object DeliveryHttp {
  def routes[F[_]: Async](quotes: DeliveryQuotes[F]): HttpRoutes[F] = ???
}
