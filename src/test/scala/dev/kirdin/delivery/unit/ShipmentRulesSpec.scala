package dev.kirdin.delivery.unit

import dev.kirdin.delivery.domain._
import dev.kirdin.delivery.pricing.ShipmentRules
import dev.kirdin.delivery.support.{Generators, Samples, TableChecks}
import munit.FunSuite
import munit.ScalaCheckSuite
import org.scalacheck.Prop.forAll

/** Проверка запроса и подготовка фактов отправления без обращения к Geo Service и хранилищу. */
class ShipmentRulesSpec extends FunSuite with ScalaCheckSuite with TableChecks {
  private val orderId = OrderId("A-1")
  private val address = Address(Samples.address)

  test("суммарный вес и сумма заказа складываются из позиций") {
    val items = List(
      Samples.standard("SKU-1", num("300"), num("1.2")),
      Samples.standard("SKU-2", num("450.50"), num("2.3"))
    )

    assertEquals(ShipmentRules.totals(items), (num("3.5"), num("750.5")))
  }

  test("пробелы по краям идентификатора заказа, адреса и артикула обрезаются") {
    val request = QuoteRequest(
      OrderId("  A-1  "),
      Address("  Москва, Тверская 12  "),
      List(Samples.standard(" SKU-1 ", 100, 1))
    )

    assertEquals(
      ShipmentRules.normalize(request),
      QuoteRequest(orderId, address, List(Samples.standard("SKU-1", 100, 1)))
    )
  }

  test("некорректный запрос отказывается причиной INVALID_REQUEST") {
    checkRows(
      ("пустой идентификатор заказа", Samples.request(orderId = ""), refused(RefusalReason.InvalidRequest)),
      ("идентификатор заказа из пробелов", Samples.request(orderId = "   "), refused(RefusalReason.InvalidRequest)),
      ("пустой адрес", Samples.request(address = ""), refused(RefusalReason.InvalidRequest)),
      ("нет позиций", Samples.request(items = Nil), refused(RefusalReason.InvalidRequest)),
      (
        "пустой артикул",
        requestOf(Samples.item("", 1, 1, Some(ItemCategory.Standard))),
        refused(RefusalReason.InvalidRequest)
      ),
      (
        "отрицательная цена",
        requestOf(Samples.standard("SKU-1", num("-0.01"), 1)),
        refused(RefusalReason.InvalidRequest)
      ),
      (
        "отрицательный вес",
        requestOf(Samples.standard("SKU-1", 1, num("-0.001"))),
        refused(RefusalReason.InvalidRequest)
      ),
      (
        "категория не задана",
        requestOf(Samples.item("SKU-1", 1, 1, None)),
        refused(RefusalReason.InvalidRequest)
      )
    )(ShipmentRules.validate)
  }

  test("нулевая цена и нулевой вес одной позиции допустимы, если суммарный вес больше нуля") {
    val items = List(
      Samples.standard("SKU-1", 0, 0),
      Samples.standard("SKU-2", num("450.50"), num("2.3"))
    )

    assertEquals(ShipmentRules.validate(Samples.request(items = items)), accepted(num("2.3"), num("450.50")))
  }

  test("нулевой суммарный вес отказывается причиной WEIGHT_NOT_POSITIVE") {
    checkRows(
      ("одна позиция 0 кг", requestOf(Samples.standard("SKU-1", 1, 0)), refused(RefusalReason.WeightNotPositive)),
      (
        "две позиции по 0 кг",
        requestOf(Samples.standard("SKU-1", 1, 0), Samples.standard("SKU-2", 1, 0)),
        refused(RefusalReason.WeightNotPositive)
      )
    )(ShipmentRules.validate)
  }

  test("вес ровно 30 кг допустим, а 30.001 кг уже нет") {
    checkRows(
      ("29.999 кг", requestOf(itemWeighing("29.999")), accepted(num("29.999"), num("1000"))),
      ("ровно 30 кг", requestOf(itemWeighing("30")), accepted(num("30"), num("1000"))),
      ("30.001 кг", requestOf(itemWeighing("30.001")), refused(RefusalReason.WeightLimitExceeded)),
      ("31 кг", requestOf(itemWeighing("31")), refused(RefusalReason.WeightLimitExceeded))
    )(ShipmentRules.validate)
  }

  test("предел веса относится ко всему отправлению, а не к отдельной позиции") {
    val light = Samples.standard("SKU-1", 100, num("10.001"))

    assertEquals(ShipmentRules.validate(Samples.request(items = List.fill(2)(light))), accepted(num("20.002"), num("200")))
    assertEquals(ShipmentRules.validate(Samples.request(items = List.fill(3)(light))), refused(RefusalReason.WeightLimitExceeded))
  }

  test("одна позиция PICKUP_ONLY в любом месте заказа делает доставку недоступной") {
    val standard = Samples.standard("SKU-1", 100, 1)
    val pickup = Samples.pickupOnly("SKU-2", 100, 1)

    checkRows(
      ("первая позиция", requestOf(pickup, standard, standard), refused(RefusalReason.PickupOnly)),
      ("средняя позиция", requestOf(standard, pickup, standard), refused(RefusalReason.PickupOnly)),
      ("последняя позиция", requestOf(standard, standard, pickup), refused(RefusalReason.PickupOnly)),
      ("позиций с признаком нет", requestOf(standard, standard), accepted(num("2"), num("200")))
    )(ShipmentRules.validate)
  }

  test("при нескольких нарушениях называется одна причина, по порядку проверки") {
    val heavyPickup = Samples.pickupOnly("SKU-2", 100, 31)

    checkRows(
      (
        "некорректный запрос раньше нулевого веса",
        requestOf(Samples.item("", 1, 0, None)),
        refused(RefusalReason.InvalidRequest)
      ),
      (
        "нулевой вес раньше PICKUP_ONLY",
        requestOf(Samples.pickupOnly("SKU-1", 100, 0)),
        refused(RefusalReason.WeightNotPositive)
      ),
      ("предел веса раньше PICKUP_ONLY", requestOf(heavyPickup), refused(RefusalReason.WeightLimitExceeded)),
      (
        "пустой адрес раньше предела веса",
        Samples.request(address = "", items = List(heavyPickup)),
        refused(RefusalReason.InvalidRequest)
      )
    )(ShipmentRules.validate)
  }

  test("успешная проверка возвращает факты отправления с обрезанными пробелами") {
    val request = QuoteRequest(
      OrderId("  A-1  "),
      Address("  Москва, Тверская 12  "),
      List(
        Samples.standard(" SKU-1 ", num("300"), num("1.2")),
        Samples.standard("SKU-2", num("450.50"), num("2.3"))
      )
    )

    assertEquals(
      ShipmentRules.validate(request),
      Right(ShipmentFacts(orderId, address, num("3.5"), num("750.5")))
    )
  }

  property("успешная проверка возвращает вес и сумму, равные суммам по позициям") {
    forAll(Generators.standardShipment) { items =>
      val outcome = ShipmentRules.validate(QuoteRequest(orderId, address, items))
      val weight = items.map(_.weightKg).sum

      if (weight == 0) outcome == refused(RefusalReason.WeightNotPositive)
      else outcome == Right(ShipmentFacts(orderId, address, weight, items.map(_.price).sum))
    }
  }

  property("заказ с позицией PICKUP_ONLY не проходит проверку, когда вес в порядке") {
    forAll(Generators.standardShipment) { items =>
      val withPickup = Samples.pickupOnly("SKU-PICKUP", 100, 1) :: items

      ShipmentRules.validate(QuoteRequest(orderId, address, withPickup)) == refused(RefusalReason.PickupOnly)
    }
  }

  test("вес и сумма для хранения отказа считаются, только если все позиции измеримы") {
    checkRows(
      ("нет позиций", requestOf(), (num("0"), num("0"))),
      (
        "отрицательная цена",
        requestOf(Samples.standard("SKU-1", num("-1"), 1)),
        (num("0"), num("0"))
      ),
      (
        "отрицательный вес",
        requestOf(Samples.standard("SKU-1", 1, num("-0.5"))),
        (num("0"), num("0"))
      ),
      (
        "все позиции измеримы",
        requestOf(Samples.standard("SKU-1", num("300"), num("0")), Samples.standard("SKU-2", num("450.50"), num("2.5"))),
        (num("2.5"), num("750.50"))
      )
    )(ShipmentRules.observedTotals)
  }

  private def num(value: String): BigDecimal = BigDecimal(value)

  private def requestOf(items: SubmittedItem*): QuoteRequest =
    Samples.request(items = items.toList)

  private def itemWeighing(weight: String): SubmittedItem =
    Samples.standard("SKU-1", 1000, num(weight))

  private def refused(reason: RefusalReason): Either[RefusalReason, ShipmentFacts] = Left(reason)

  private def accepted(weight: BigDecimal, amount: BigDecimal): Either[RefusalReason, ShipmentFacts] =
    Right(ShipmentFacts(orderId, address, weight, amount))
}
