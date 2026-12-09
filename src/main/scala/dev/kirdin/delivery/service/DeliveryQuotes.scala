package dev.kirdin.delivery.service

import cats.MonadThrow
import cats.effect.Clock
import dev.kirdin.delivery.algebra.{DeliveryQuotes => Quotes, GeoClient, QuoteStore}
import dev.kirdin.delivery.domain._

object LiveDeliveryQuotes {
  def apply[F[_]: MonadThrow: Clock](
      geo: GeoClient[F],
      store: QuoteStore[F]
  ): Quotes[F] =
    new Quotes[F] {
      def calculate(request: QuoteRequest): F[QuoteOutcome] = ???

      def latest(orderId: OrderId): F[Option[StoredQuote]] = ???
    }
}
