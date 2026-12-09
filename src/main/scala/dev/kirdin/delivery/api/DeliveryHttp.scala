package dev.kirdin.delivery.api

import cats.effect.{Async, Sync}
import cats.syntax.all._
import dev.kirdin.delivery.algebra.DeliveryQuotes
import dev.kirdin.delivery.domain._
import org.http4s.HttpRoutes
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.generic.auto._
import sttp.tapir.json.circe._
import sttp.tapir.server.http4s.{Http4sServerInterpreter, Http4sServerOptions}
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler
import sttp.tapir.server.model.ValuedEndpointOutput

import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object DeliveryHttp {
  private val instantFormat = DateTimeFormatter.ISO_INSTANT

  def routes[F[_]: Async](quotes: DeliveryQuotes[F]): HttpRoutes[F] =
    operations(quotes) <+> ApiDocs.routes[F]

  private def operations[F[_]: Async](quotes: DeliveryQuotes[F]): HttpRoutes[F] =
    Http4sServerInterpreter[F](options).toRoutes(
      List(
        Endpoints.calculate.serverLogic[F](calculate(quotes)),
        Endpoints.latest.serverLogic[F](latest(quotes))
      )
    )

  private def options[F[_]](implicit F: Sync[F]): Http4sServerOptions[F] =
    Http4sServerOptions
      .customiseInterceptors[F]
      .decodeFailureHandler(DefaultDecodeFailureHandler[F].response(message => unreadableRequest(message)))
      .options

  private def unreadableRequest(message: String): ValuedEndpointOutput[(StatusCode, BadRequestError)] = {
    val error = BadRequestError(RefusalReason.InvalidRequest.code, s"Запрос не соответствует формату: $message")

    ValuedEndpointOutput(statusCode.and(jsonBody[BadRequestError]), (StatusCode.BadRequest, error))
  }

  private def calculate[F[_]: Async](
    quotes: DeliveryQuotes[F]
  )(dto: QuoteRequestDto): F[Either[ApiError, OfferDto]] = {
    val request = QuoteRequest(
      orderId = OrderId(dto.orderId),
      address = Address(dto.address),
      items = dto.items.map { item =>
        SubmittedItem(
          sku = Sku(item.sku),
          price = item.price,
          weightKg = item.weightKg,
          category = ItemCategory.fromCode(item.category)
        )
      }
    )
    quotes.calculate(request).map {
      case QuoteOutcome.Offered(offer) => Right(toOffer(offer))
      case QuoteOutcome.Refused(reason) => Left(toError(reason))
    }
  }

  private def latest[F[_]: Async](
    quotes: DeliveryQuotes[F]
  )(orderId: String): F[Either[NotFoundError, StoredQuoteDto]] =
    quotes.latest(OrderId(orderId)).map {
      case Some(quote) => Right(toStored(quote))
      case None =>
        Left(NotFoundError("NOT_FOUND", "Расчёт для этого заказа не найден"))
    }

  private def toOffer(offer: DeliveryOffer): OfferDto =
    OfferDto(
      orderId = offer.orderId.value,
      zone = offer.zone.code,
      weightKg = offer.weightKg,
      cost = offer.cost
    )

  private def toStored(quote: StoredQuote): StoredQuoteDto =
    StoredQuoteDto(
      orderId = quote.orderId.value,
      address = quote.address.value,
      zone = quote.zone.map(_.code),
      weightKg = quote.weightKg,
      orderAmount = quote.orderAmount,
      cost = quote.cost,
      reason = quote.reason.map(_.code),
      createdAt = instantFormat.format(quote.createdAt.atOffset(ZoneOffset.UTC))
    )

  private def toError(reason: RefusalReason): ApiError =
    reason match {
      case RefusalReason.InvalidRequest => BadRequestError(reason.code, reason.message)
      case RefusalReason.GeoUnavailable => BadGatewayError(reason.code, reason.message)
      case RefusalReason.GeoTimeout     => GatewayTimeoutError(reason.code, reason.message)
      case RefusalReason.WeightNotPositive | RefusalReason.WeightLimitExceeded | RefusalReason.PickupOnly =>
        UnprocessableError(reason.code, reason.message)
    }
}
