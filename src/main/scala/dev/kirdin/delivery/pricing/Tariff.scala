package dev.kirdin.delivery.pricing

import dev.kirdin.delivery.domain.DeliveryZone

object Tariff {
  val IncludedWeightKg: BigDecimal = BigDecimal(5)
  val ExtraPerStartedKg: BigDecimal = BigDecimal(50)
  val MaxWeightKg: BigDecimal = BigDecimal(30)
  val LocalFreeFrom: BigDecimal = BigDecimal(5000)
  val RegionalFreeFrom: BigDecimal = BigDecimal(8000)

  def baseFare(zone: DeliveryZone): BigDecimal = ???

  def extraWeightCharge(weightKg: BigDecimal): BigDecimal = ???

  def freeDelivery(zone: DeliveryZone, orderAmount: BigDecimal): Boolean = ???

  def deliveryCost(zone: DeliveryZone, weightKg: BigDecimal, orderAmount: BigDecimal): BigDecimal = ???
}
