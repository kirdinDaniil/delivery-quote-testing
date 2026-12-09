package dev.kirdin.delivery.geo

import cats.effect.Async
import cats.effect.syntax.all._
import cats.syntax.all._
import dev.kirdin.delivery.algebra.GeoClient
import dev.kirdin.delivery.domain.{Address, DeliveryZone}
import io.circe.{Decoder, Json}
import org.http4s.circe.CirceEntityCodec._
import org.http4s.client.Client
import org.http4s.headers.Accept
import org.http4s.{DecodeFailure, MediaType, Method, Request, Response, Status, Uri}

import scala.concurrent.duration.FiniteDuration

object HttpGeoClient {
  final case class ZoneReply(zone: String)
  object ZoneReply {
    implicit val decoder: Decoder[ZoneReply] = Decoder.instance(_.get[String]("zone").map(ZoneReply(_)))
  }

  def apply[F[_]: Async](client: Client[F], baseUri: Uri, timeout: FiniteDuration): GeoClient[F] =
    new GeoClient[F] {
      private val target = baseUri / "v1" / "zones"

      def classify(address: Address): F[DeliveryZone] =
        requestZone(address)
          .adaptError {
            case failure: GeoFailure => failure
            case other               => GeoUnreachable(describe(other))
          }
          .timeoutTo(timeout, GeoTimedOut(s"Geo Service не ответил за ${timeout.toMillis} мс").raiseError)

      private def requestZone(address: Address): F[DeliveryZone] = {
        val request = Request[F](Method.POST, target)
          .withHeaders(Accept(MediaType.application.json))
          .withEntity(Json.obj("address" -> Json.fromString(address.value)))

        client.run(request).use { response =>
          if (response.status != Status.Ok)
            GeoContractBroken(s"Geo Service вернул статус ${response.status.code}").raiseError[F, DeliveryZone]
          else zoneOf(response)
        }
      }

      private def zoneOf(response: Response[F]): F[DeliveryZone] =
        response
          .as[ZoneReply]
          .adaptError { case failure: DecodeFailure =>
            GeoContractBroken(s"Ответ Geo Service не соответствует контракту: ${failure.getMessage}")
          }
          .flatMap { reply =>
            DeliveryZone
              .fromCode(reply.zone)
              .liftTo[F](GeoContractBroken(s"Geo Service вернул неизвестную зону: ${reply.zone}"))
          }

      private def describe(error: Throwable): String =
        Option(error.getMessage).filter(_.nonEmpty).getOrElse(error.getClass.getSimpleName)
    }
}
