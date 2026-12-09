package dev.kirdin.delivery.support

import dev.kirdin.delivery.domain.{DeliveryZone, ItemCategory, Sku, SubmittedItem}
import org.scalacheck.Gen

/** Генераторы значений для проверки свойств. Величины кратны грамму и копейке. */
object Generators {
  val zone: Gen[DeliveryZone] = Gen.oneOf(DeliveryZone.all)

  /** Вес отправления в пределах правила: от 1 г до 30 кг включительно. */
  val allowedWeightKg: Gen[BigDecimal] = grams(1, 30000)

  /** Любой положительный вес, в том числе за пределом в 30 кг. */
  val anyWeightKg: Gen[BigDecimal] = grams(1, 50000)

  /** Сумма, которая не даёт бесплатной доставки ни в одной зоне. */
  val smallAmount: Gen[BigDecimal] = kopecks(0, 499999)

  /** Сумма, которая даёт бесплатную доставку и в LOCAL, и в REGIONAL. */
  val largeAmount: Gen[BigDecimal] = kopecks(800000, 10000000)

  /** Любая сумма заказа от нуля до 100 000. */
  val amount: Gen[BigDecimal] = kopecks(0, 10000000)

  /** Отправление из стандартных позиций общим весом не больше 20 кг. */
  val standardShipment: Gen[List[SubmittedItem]] =
    Gen.chooseNum(1, 10).flatMap(count => Gen.listOfN(count, standardItem))

  private val standardItem: Gen[SubmittedItem] =
    for {
      sku <- Gen.alphaNumStr.map("SKU-" + _)
      price <- kopecks(0, 500000)
      weight <- grams(0, 2000)
    } yield SubmittedItem(Sku(sku), price, weight, Some(ItemCategory.Standard))

  private def grams(min: Long, max: Long): Gen[BigDecimal] =
    Gen.chooseNum(min, max).map(value => BigDecimal(value) / 1000)

  private def kopecks(min: Long, max: Long): Gen[BigDecimal] =
    Gen.chooseNum(min, max).map(value => BigDecimal(value) / 100)
}
