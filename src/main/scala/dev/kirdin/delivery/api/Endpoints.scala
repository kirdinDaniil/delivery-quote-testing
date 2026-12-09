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
      .out(jsonBody[OfferDto])
      .errorOut(
        oneOf[ApiError](
          oneOfVariant(statusCode(StatusCode.BadRequest).and(jsonBody[BadRequestError])),
          oneOfVariant(statusCode(StatusCode.UnprocessableEntity).and(jsonBody[UnprocessableError])),
          oneOfVariant(statusCode(StatusCode.BadGateway).and(jsonBody[BadGatewayError])),
          oneOfVariant(statusCode(StatusCode.GatewayTimeout).and(jsonBody[GatewayTimeoutError]))
        )
      )
      .description("Рассчитать предложение по доставке. В отказе нет рассчитанной стоимости.")

  val latest: PublicEndpoint[String, NotFoundError, StoredQuoteDto, Any] =
    endpoint.get
      .in("api" / "v1" / "delivery" / "quotes" / path[String]("orderId"))
      .out(jsonBody[StoredQuoteDto])
      .errorOut(statusCode(StatusCode.NotFound).and(jsonBody[NotFoundError]))
      .description("Последний сохранённый расчёт заказа, включая отказ.")
}
