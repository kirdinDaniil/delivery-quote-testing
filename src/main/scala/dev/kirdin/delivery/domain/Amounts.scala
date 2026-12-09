package dev.kirdin.delivery.domain

import scala.math.BigDecimal.RoundingMode

object Amounts {
  val Zero: BigDecimal = BigDecimal(0)

  def normalize(value: BigDecimal): BigDecimal = {
    val plain = value.bigDecimal.stripTrailingZeros
    val scaled = if (plain.scale < 0) plain.setScale(0) else plain
    BigDecimal(scaled)
  }

  def same(left: BigDecimal, right: BigDecimal): Boolean =
    left.compare(right) == 0

  def roundUpToWhole(value: BigDecimal): BigDecimal =
    value.setScale(0, RoundingMode.CEILING)
}
