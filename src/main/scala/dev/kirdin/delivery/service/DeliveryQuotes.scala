package dev.kirdin.delivery.service

import cats.MonadThrow
import cats.effect.Clock
import cats.syntax.all._
import dev.kirdin.delivery.algebra.{DeliveryQuotes => Quotes, GeoClient, QuoteStore}
import dev.kirdin.delivery.domain._
import dev.kirdin.delivery.geo.GeoTimedOut
import dev.kirdin.delivery.pricing.{ShipmentRules, Tariff}

object LiveDeliveryQuotes {
  def apply[F[_]: MonadThrow: Clock](
      geo: GeoClient[F],
      store: QuoteStore[F]
  ): Quotes[F] =
    new Quotes[F] {
      def calculate(request: QuoteRequest): F[QuoteOutcome] =
        ShipmentRules.validate(request) match {
          case Left(reason) =>
            refuse(request, reason, zone = None).as(QuoteOutcome.Refused(reason))
          case Right(facts) =>
            geo.classify(facts.address).attempt.flatMap {
              case Left(error) =>
                val reason = refusalOf(error)
                refuse(request, reason, zone = None).as(QuoteOutcome.Refused(reason))
              case Right(zone) =>
                val cost = Tariff.deliveryCost(zone, facts.weightKg, facts.orderAmount)
                val offer = DeliveryOffer(facts.orderId, zone, facts.weightKg, cost)
                for {
                  now <- Clock[F].realTimeInstant
                  _ <- store.save(
                    StoredQuote(
                      orderId = facts.orderId,
                      address = facts.address,
                      zone = Some(zone),
                      weightKg = facts.weightKg,
                      orderAmount = facts.orderAmount,
                      cost = Some(cost),
                      reason = None,
                      createdAt = now
                    )
                  )
                } yield QuoteOutcome.Offered(offer)
            }
        }

      def latest(orderId: OrderId): F[Option[StoredQuote]] =
        store.findLatest(OrderId(orderId.value.trim))

      private def refusalOf(error: Throwable): RefusalReason =
        error match {
          case _: GeoTimedOut => RefusalReason.GeoTimeout
          case _              => RefusalReason.GeoUnavailable
        }

      private def refuse(request: QuoteRequest, reason: RefusalReason, zone: Option[DeliveryZone]): F[Unit] = {
        val normalized = ShipmentRules.normalize(request)
        val (weight, amount) = ShipmentRules.observedTotals(normalized)
        Clock[F].realTimeInstant.flatMap { now =>
          store.save(
            StoredQuote(
              orderId = normalized.orderId,
              address = normalized.address,
              zone = zone,
              weightKg = weight,
              orderAmount = amount,
              cost = None,
              reason = Some(reason),
              createdAt = now
            )
          )
        }
      }
    }
}
