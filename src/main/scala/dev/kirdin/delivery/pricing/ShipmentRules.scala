package dev.kirdin.delivery.pricing

import dev.kirdin.delivery.domain._

object ShipmentRules {
  def totals(items: List[SubmittedItem]): (BigDecimal, BigDecimal) = {
    val weight = items.foldLeft(Amounts.Zero)((acc, item) => acc + item.weightKg)
    val amount = items.foldLeft(Amounts.Zero)((acc, item) => acc + item.price)
    (Amounts.normalize(weight), Amounts.normalize(amount))
  }

  def normalize(request: QuoteRequest): QuoteRequest =
    request.copy(
      orderId = OrderId(request.orderId.value.trim),
      address = Address(request.address.value.trim),
      items = request.items.map(item => item.copy(sku = Sku(item.sku.value.trim)))
    )

  def validate(request: QuoteRequest): Either[RefusalReason, ShipmentFacts] = {
    val normalized = normalize(request)
    if (!structurallyValid(normalized)) Left(RefusalReason.InvalidRequest)
    else {
      val (weight, amount) = totals(normalized.items)
      if (weight.compare(Amounts.Zero) <= 0) Left(RefusalReason.WeightNotPositive)
      else if (weight.compare(Tariff.MaxWeightKg) > 0) Left(RefusalReason.WeightLimitExceeded)
      else if (normalized.items.exists(_.category.contains(ItemCategory.PickupOnly))) Left(RefusalReason.PickupOnly)
      else
        Right(
          ShipmentFacts(
            orderId = normalized.orderId,
            address = normalized.address,
            weightKg = weight,
            orderAmount = amount
          )
        )
    }
  }

  def observedTotals(request: QuoteRequest): (BigDecimal, BigDecimal) = {
    val normalized = normalize(request)
    val measurable = normalized.items.forall(item => item.price >= 0 && item.weightKg >= 0)
    if (normalized.items.nonEmpty && measurable) totals(normalized.items)
    else (Amounts.Zero, Amounts.Zero)
  }

  private def structurallyValid(request: QuoteRequest): Boolean =
    request.orderId.value.nonEmpty &&
      request.address.value.nonEmpty &&
      request.items.nonEmpty &&
      request.items.forall { item =>
        item.sku.value.nonEmpty &&
          item.price >= 0 &&
          item.weightKg >= 0 &&
          item.category.isDefined
      }
}
