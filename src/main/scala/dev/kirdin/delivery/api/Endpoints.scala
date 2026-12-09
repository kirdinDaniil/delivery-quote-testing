package dev.kirdin.delivery.api

import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.generic.auto._
import sttp.tapir.json.circe._

object Endpoints {
  val calculate: PublicEndpoint[QuoteRequestDto, ApiError, OfferDto, Any] =
    endpoint.post
      .in("api" / "v1" / "delivery" / "quotes")
      .in(jsonBody[QuoteRequestDto])
      .out(jsonBody[OfferDto].description("Предложение по доставке: заказ, зона, вес и стоимость."))
      .errorOut(
        oneOf[ApiError](
          oneOfVariant(
            statusCode(StatusCode.BadRequest).description("Отказ INVALID_REQUEST.").and(jsonBody[BadRequestError])
          ),
          oneOfVariant(
            statusCode(StatusCode.UnprocessableEntity)
              .description("Отказ WEIGHT_NOT_POSITIVE, WEIGHT_LIMIT_EXCEEDED или PICKUP_ONLY.")
              .and(jsonBody[UnprocessableError])
          ),
          oneOfVariant(
            statusCode(StatusCode.BadGateway).description("Отказ GEO_UNAVAILABLE.").and(jsonBody[BadGatewayError])
          ),
          oneOfVariant(
            statusCode(StatusCode.GatewayTimeout).description("Отказ GEO_TIMEOUT.").and(jsonBody[GatewayTimeoutError])
          )
        )
      )
      .description("Рассчитать предложение по доставке. В отказе нет рассчитанной стоимости.")

  val latest: PublicEndpoint[String, NotFoundError, StoredQuoteDto, Any] =
    endpoint.get
      .in("api" / "v1" / "delivery" / "quotes" / path[String]("orderId"))
      .out(jsonBody[StoredQuoteDto].description("Последний расчёт заказа, включая отказ."))
      .errorOut(
        statusCode(StatusCode.NotFound).description("Отказ NOT_FOUND.").and(jsonBody[NotFoundError])
      )
      .description("Последний сохранённый расчёт заказа, включая отказ.")
}
