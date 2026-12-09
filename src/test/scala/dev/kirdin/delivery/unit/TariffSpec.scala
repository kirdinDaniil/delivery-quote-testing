package dev.kirdin.delivery.unit

import dev.kirdin.delivery.domain.DeliveryZone.{Local, Regional, Remote}
import dev.kirdin.delivery.pricing.Tariff
import dev.kirdin.delivery.support.{Generators, TableChecks}
import munit.FunSuite
import munit.ScalaCheckSuite
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** Правила стоимости доставки, каждое в изоляции от запроса, Geo Service и хранилища. */
class TariffSpec extends FunSuite with ScalaCheckSuite with TableChecks {
  // Сумма ниже порогов бесплатной доставки во всех зонах.
  private val Paid = BigDecimal(1000)

  test("базовая стоимость доставки зависит только от зоны") {
    checkRows(
      ("LOCAL", Local, BigDecimal(300)),
      ("REGIONAL", Regional, BigDecimal(500)),
      ("REMOTE", Remote, BigDecimal(800))
    )(Tariff.baseFare)
  }

  test("доплата за вес до 5 кг включительно не начисляется") {
    checkRows(
      ("0.001 кг", BigDecimal("0.001"), BigDecimal(0)),
      ("4.999 кг", BigDecimal("4.999"), BigDecimal(0)),
      ("ровно 5 кг", BigDecimal(5), BigDecimal(0))
    )(Tariff.extraWeightCharge)
  }

  test("сверх 5 кг начисляется 50 за каждый полный или неполный килограмм") {
    checkRows(
      ("5.001 кг: один начатый", BigDecimal("5.001"), BigDecimal(50)),
      ("5.5 кг: один начатый", BigDecimal("5.5"), BigDecimal(50)),
      ("ровно 6 кг: один килограмм", BigDecimal(6), BigDecimal(50)),
      ("6.001 кг: два начатых", BigDecimal("6.001"), BigDecimal(100)),
      ("7.25 кг: три начатых", BigDecimal("7.25"), BigDecimal(150)),
      ("12 кг: семь", BigDecimal(12), BigDecimal(350)),
      ("30 кг: предел веса", BigDecimal(30), BigDecimal(1250))
    )(Tariff.extraWeightCharge)
  }

  test("бесплатная доставка включается от порога включительно и не действует в REMOTE") {
    checkRows(
      ("LOCAL ниже порога", (Local, BigDecimal("4999.99")), false),
      ("LOCAL ровно порог", (Local, BigDecimal(5000)), true),
      ("LOCAL выше порога", (Local, BigDecimal("49999.99")), true),
      ("REGIONAL ниже порога", (Regional, BigDecimal("7999.99")), false),
      ("REGIONAL ровно порог", (Regional, BigDecimal(8000)), true),
      ("REMOTE пустой заказ", (Remote, BigDecimal(0)), false),
      ("REMOTE 5000", (Remote, BigDecimal(5000)), false),
      ("REMOTE 8000", (Remote, BigDecimal(8000)), false),
      ("REMOTE миллион", (Remote, BigDecimal(1000000)), false)
    ) { case (zone, amount) => Tariff.freeDelivery(zone, amount) }
  }

  test("стоимость без бесплатной доставки складывается из тарифа зоны и доплаты за вес") {
    checkRows(
      ("LOCAL 5 кг", (Local, BigDecimal(5)), BigDecimal(300)),
      ("LOCAL 5.001 кг", (Local, BigDecimal("5.001")), BigDecimal(350)),
      ("REGIONAL 6 кг", (Regional, BigDecimal(6)), BigDecimal(550)),
      ("REMOTE 30 кг", (Remote, BigDecimal(30)), BigDecimal(2050))
    ) { case (zone, weight) => Tariff.deliveryCost(zone, weight, Paid) }
  }

  test("бесплатная доставка снимает и доплату за вес") {
    checkRows(
      ("LOCAL от 5000, 20 кг", (Local, BigDecimal(20), BigDecimal(5000)), BigDecimal(0)),
      ("REGIONAL от 8000, 30 кг", (Regional, BigDecimal(30), BigDecimal(8000)), BigDecimal(0))
    ) { case (zone, weight, amount) => Tariff.deliveryCost(zone, weight, amount) }
  }

  test("в REMOTE стоимость не зависит от суммы заказа") {
    checkRows(
      ("сумма 0", BigDecimal(0), BigDecimal(2050)),
      ("сумма 5000", BigDecimal(5000), BigDecimal(2050)),
      ("сумма 8000", BigDecimal(8000), BigDecimal(2050)),
      ("сумма 1000000", BigDecimal(1000000), BigDecimal(2050))
    )(amount => Tariff.deliveryCost(Remote, BigDecimal(30), amount))
  }

  property("стоимость доставки не бывает отрицательной") {
    forAll(Generators.zone, Generators.allowedWeightKg, Generators.amount) { (zone, weight, amount) =>
      Tariff.deliveryCost(zone, weight, amount) >= 0
    }
  }

  property("в REMOTE стоимость никогда не ниже базового тарифа") {
    forAll(Generators.allowedWeightKg, Generators.amount) { (weight, amount) =>
      Tariff.deliveryCost(Remote, weight, amount) >= Tariff.baseFare(Remote)
    }
  }

  property("бесплатная доставка не зависит от веса отправления") {
    forAll(Generators.allowedWeightKg, Generators.largeAmount) {
      (weight, amount) =>
        Tariff.deliveryCost(Local, weight, amount) == 0 &&
          Tariff.deliveryCost(Regional, weight, amount) == 0
    }
  }

  property("пока сумма ниже порога, стоимость равна тарифу зоны плюс доплата за вес") {
    forAll(Generators.zone, Generators.allowedWeightKg, Generators.smallAmount) { (zone, weight, amount) =>
      val cost = Tariff.deliveryCost(zone, weight, amount)
      !Tariff.freeDelivery(zone, amount) &&
      cost == Tariff.baseFare(zone) + Tariff.extraWeightCharge(weight)
    }
  }

  property("доплата кратна 50 и равна нулю ровно при весе до 5 кг") {
    forAll(Generators.anyWeightKg) { weight =>
      val extra = Tariff.extraWeightCharge(weight)
      extra % 50 == 0 && (extra == 0) == (weight <= 5)
    }
  }

  property("стоимость не убывает с ростом веса при той же зоне и сумме") {
    forAll(Generators.zone, Generators.amount, Generators.allowedWeightKg, Generators.allowedWeightKg) {
      (zone, amount, lighter, heavier) =>
        val (light, heavy) = (lighter.min(heavier), lighter.max(heavier))
        Tariff.deliveryCost(zone, light, amount) <= Tariff.deliveryCost(zone, heavy, amount)
    }
  }

  property("внутри начатого килограмма цена не меняется, на границе прибавляется 50") {
    forAll(Generators.zone, Generators.smallAmount, Gen.chooseNum(5, 29)) { (zone, amount, wholeKg) =>
      val weight = BigDecimal(wholeKg)
      Tariff.deliveryCost(zone, weight, amount) + 50 == Tariff.deliveryCost(zone, weight + BigDecimal("0.001"), amount)
    }
  }
}
