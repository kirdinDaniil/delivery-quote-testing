package dev.kirdin.delivery.pricing

import dev.kirdin.delivery.domain.{Amounts, DeliveryZone}

object Tariff {
  val IncludedWeightKg: BigDecimal = BigDecimal(5)
  val ExtraPerStartedKg: BigDecimal = BigDecimal(50)
  val MaxWeightKg: BigDecimal = BigDecimal(30)
  val LocalFreeFrom: BigDecimal = BigDecimal(5000)
  val RegionalFreeFrom: BigDecimal = BigDecimal(8000)

  def baseFare(zone: DeliveryZone): BigDecimal =
    zone match {
      case DeliveryZone.Local    => BigDecimal(300)
      case DeliveryZone.Regional => BigDecimal(500)
      case DeliveryZone.Remote   => BigDecimal(800)
    }

  def extraWeightCharge(weightKg: BigDecimal): BigDecimal = {
    val excess = weightKg - IncludedWeightKg
    if (excess.compare(Amounts.Zero) <= 0) Amounts.Zero
    else Amounts.normalize(Amounts.roundUpToWhole(excess) * ExtraPerStartedKg)
  }

  def freeDelivery(zone: DeliveryZone, orderAmount: BigDecimal): Boolean =
    zone match {
      case DeliveryZone.Local    => orderAmount.compare(LocalFreeFrom) >= 0
      case DeliveryZone.Regional => orderAmount.compare(RegionalFreeFrom) >= 0
      case DeliveryZone.Remote   => false
    }

  def deliveryCost(zone: DeliveryZone, weightKg: BigDecimal, orderAmount: BigDecimal): BigDecimal = {
    val cost =
      if (freeDelivery(zone, orderAmount)) Amounts.Zero
      else Amounts.normalize(baseFare(zone) + extraWeightCharge(weightKg))
    if (cost.compare(Amounts.Zero) < 0)
      throw new IllegalStateException("Стоимость доставки не может быть отрицательной")
    cost
  }
}
