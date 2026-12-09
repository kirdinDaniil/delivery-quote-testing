package dev.kirdin.delivery.api

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto._
import sttp.tapir.Schema

final case class ItemDto(sku: String, price: BigDecimal, weightKg: BigDecimal, category: String)
object ItemDto {
  implicit val encoder: Encoder[ItemDto] = deriveEncoder
  implicit val decoder: Decoder[ItemDto] = deriveDecoder
  implicit val schema: Schema[ItemDto] = Schema.derived[ItemDto]
}

final case class QuoteRequestDto(orderId: String, address: String, items: List[ItemDto])
object QuoteRequestDto {
  implicit val encoder: Encoder[QuoteRequestDto] = deriveEncoder
  implicit val decoder: Decoder[QuoteRequestDto] = deriveDecoder
  implicit val schema: Schema[QuoteRequestDto] =
    Schema.derived[QuoteRequestDto].modify(_.items)(_.copy(isOptional = false))
}

final case class OfferDto(orderId: String, zone: String, weightKg: BigDecimal, cost: BigDecimal)
object OfferDto {
  implicit val encoder: Encoder[OfferDto] = deriveEncoder
  implicit val decoder: Decoder[OfferDto] = deriveDecoder
}

final case class StoredQuoteDto(
    orderId: String,
    address: String,
    zone: Option[String],
    weightKg: BigDecimal,
    orderAmount: BigDecimal,
    cost: Option[BigDecimal],
    reason: Option[String],
    createdAt: String
)
object StoredQuoteDto {
  implicit val encoder: Encoder[StoredQuoteDto] = deriveEncoder
  implicit val decoder: Decoder[StoredQuoteDto] = deriveDecoder
}

sealed trait ApiError
final case class BadRequestError(code: String, message: String) extends ApiError
object BadRequestError {
  implicit val encoder: Encoder[BadRequestError] = deriveEncoder
  implicit val decoder: Decoder[BadRequestError] = deriveDecoder
}

final case class UnprocessableError(code: String, message: String) extends ApiError
object UnprocessableError {
  implicit val encoder: Encoder[UnprocessableError] = deriveEncoder
  implicit val decoder: Decoder[UnprocessableError] = deriveDecoder
}

final case class BadGatewayError(code: String, message: String) extends ApiError
object BadGatewayError {
  implicit val encoder: Encoder[BadGatewayError] = deriveEncoder
  implicit val decoder: Decoder[BadGatewayError] = deriveDecoder
}

final case class GatewayTimeoutError(code: String, message: String) extends ApiError
object GatewayTimeoutError {
  implicit val encoder: Encoder[GatewayTimeoutError] = deriveEncoder
  implicit val decoder: Decoder[GatewayTimeoutError] = deriveDecoder
}

final case class NotFoundError(code: String, message: String)
object NotFoundError {
  implicit val encoder: Encoder[NotFoundError] = deriveEncoder
  implicit val decoder: Decoder[NotFoundError] = deriveDecoder
}
