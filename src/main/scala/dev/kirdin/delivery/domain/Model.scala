package dev.kirdin.delivery.domain

import java.time.Instant

final case class OrderId(value: String)
final case class Address(value: String)
final case class Sku(value: String)

sealed abstract class ItemCategory(val code: String)
object ItemCategory {
  case object Standard extends ItemCategory("STANDARD")
  case object PickupOnly extends ItemCategory("PICKUP_ONLY")

  val all: List[ItemCategory] = List(Standard, PickupOnly)

  def fromCode(code: String): Option[ItemCategory] =
    all.find(_.code == code)
}

sealed abstract class DeliveryZone(val code: String)
object DeliveryZone {
  case object Local extends DeliveryZone("LOCAL")
  case object Regional extends DeliveryZone("REGIONAL")
  case object Remote extends DeliveryZone("REMOTE")

  val all: List[DeliveryZone] = List(Local, Regional, Remote)

  def fromCode(code: String): Option[DeliveryZone] =
    all.find(_.code == code)
}

final case class SubmittedItem(
    sku: Sku,
    price: BigDecimal,
    weightKg: BigDecimal,
    category: Option[ItemCategory]
)

final case class QuoteRequest(
    orderId: OrderId,
    address: Address,
    items: List[SubmittedItem]
)

sealed abstract class RefusalReason(val code: String, val message: String)
object RefusalReason {
  case object InvalidRequest
      extends RefusalReason(
        "INVALID_REQUEST",
        "Запрос должен содержать непустой идентификатор заказа, адрес и позиции с неотрицательной ценой и неотрицательным весом"
      )

  case object WeightNotPositive
      extends RefusalReason(
        "WEIGHT_NOT_POSITIVE",
        "Вес отправления должен быть больше нуля"
      )

  case object WeightLimitExceeded
      extends RefusalReason(
        "WEIGHT_LIMIT_EXCEEDED",
        "Вес отправления не может превышать 30 кг"
      )

  case object PickupOnly
      extends RefusalReason(
        "PICKUP_ONLY",
        "Заказ содержит товар, доступный только для самовывоза"
      )

  case object GeoUnavailable
      extends RefusalReason(
        "GEO_UNAVAILABLE",
        "Ответ Geo Service не соответствует контракту, зона доставки не определена"
      )

  case object GeoTimeout
      extends RefusalReason(
        "GEO_TIMEOUT",
        "Geo Service не ответил в отведённое время, зона доставки не определена"
      )

  val all: List[RefusalReason] = List(
    InvalidRequest,
    WeightNotPositive,
    WeightLimitExceeded,
    PickupOnly,
    GeoUnavailable,
    GeoTimeout
  )

  def fromCode(code: String): Option[RefusalReason] =
    all.find(_.code == code)
}

final case class ShipmentFacts(
    orderId: OrderId,
    address: Address,
    weightKg: BigDecimal,
    orderAmount: BigDecimal
)

final case class DeliveryOffer(
    orderId: OrderId,
    zone: DeliveryZone,
    weightKg: BigDecimal,
    cost: BigDecimal
)

sealed trait QuoteOutcome
object QuoteOutcome {
  final case class Offered(offer: DeliveryOffer) extends QuoteOutcome
  final case class Refused(reason: RefusalReason) extends QuoteOutcome
}

final case class StoredQuote(
    orderId: OrderId,
    address: Address,
    zone: Option[DeliveryZone],
    weightKg: BigDecimal,
    orderAmount: BigDecimal,
    cost: Option[BigDecimal],
    reason: Option[RefusalReason],
    createdAt: Instant
)
