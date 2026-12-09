package dev.kirdin.delivery.pricing

import dev.kirdin.delivery.domain._

object ShipmentRules {
  def totals(items: List[SubmittedItem]): (BigDecimal, BigDecimal) = ???

  def normalize(request: QuoteRequest): QuoteRequest = ???

  def validate(request: QuoteRequest): Either[RefusalReason, ShipmentFacts] = ???

  def observedTotals(request: QuoteRequest): (BigDecimal, BigDecimal) = ???
}
