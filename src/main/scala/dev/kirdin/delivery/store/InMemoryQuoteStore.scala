package dev.kirdin.delivery.store

import cats.Monad
import cats.effect.Ref
import cats.syntax.all._
import dev.kirdin.delivery.algebra.QuoteStore
import dev.kirdin.delivery.domain._

object InMemoryQuoteStore {
  def apply[F[_]: Monad: Ref.Make]: F[QuoteStore[F]] =
    Ref.of[F, Vector[StoredQuote]](Vector.empty).map { ref =>
      new QuoteStore[F] {
        def save(quote: StoredQuote): F[Unit] =
          ref.update(_ :+ normalize(quote))

        def findLatest(orderId: OrderId): F[Option[StoredQuote]] =
          ref.get.map(_.findLast(_.orderId == orderId))

        def findAll(orderId: OrderId): F[List[StoredQuote]] =
          ref.get.map(_.filter(_.orderId == orderId).toList)
      }
    }

  private def normalize(quote: StoredQuote): StoredQuote =
    quote.copy(
      weightKg = Amounts.normalize(quote.weightKg),
      orderAmount = Amounts.normalize(quote.orderAmount),
      cost = quote.cost.map(Amounts.normalize)
    )
}
