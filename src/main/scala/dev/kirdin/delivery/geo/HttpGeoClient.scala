package dev.kirdin.delivery.geo

import cats.effect.Async
import dev.kirdin.delivery.algebra.GeoClient
import dev.kirdin.delivery.domain.{Address, DeliveryZone}
import org.http4s.Uri
import org.http4s.client.Client

import scala.concurrent.duration.FiniteDuration

object HttpGeoClient {
  def apply[F[_]: Async](client: Client[F], baseUri: Uri, timeout: FiniteDuration): GeoClient[F] =
    new GeoClient[F] {
      def classify(address: Address): F[DeliveryZone] = ???
    }
}
