package dev.kirdin.delivery.algebra

import dev.kirdin.delivery.domain._

trait GeoClient[F[_]] {
  def classify(address: Address): F[DeliveryZone]
}

trait QuoteStore[F[_]] {
  def save(quote: StoredQuote): F[Unit]
  def findLatest(orderId: OrderId): F[Option[StoredQuote]]
  def findAll(orderId: OrderId): F[List[StoredQuote]]
}

trait DeliveryQuotes[F[_]] {
  def calculate(request: QuoteRequest): F[QuoteOutcome]
  def latest(orderId: OrderId): F[Option[StoredQuote]]
}
