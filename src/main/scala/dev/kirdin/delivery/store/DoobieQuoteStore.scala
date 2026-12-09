package dev.kirdin.delivery.store

import cats.effect.MonadCancelThrow
import dev.kirdin.delivery.algebra.QuoteStore
import dev.kirdin.delivery.domain._
import doobie.Transactor

object DoobieQuoteStore {
  def apply[F[_]: MonadCancelThrow](xa: Transactor[F]): QuoteStore[F] =
    new QuoteStore[F] {
      def save(quote: StoredQuote): F[Unit] = ???

      def findLatest(orderId: OrderId): F[Option[StoredQuote]] = ???

      def findAll(orderId: OrderId): F[List[StoredQuote]] = ???
    }
}
