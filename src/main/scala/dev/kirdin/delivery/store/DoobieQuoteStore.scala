package dev.kirdin.delivery.store

import cats.effect.MonadCancelThrow
import cats.syntax.all._
import dev.kirdin.delivery.algebra.QuoteStore
import dev.kirdin.delivery.domain._
import doobie._
import doobie.implicits._
import doobie.postgres.implicits._

import java.time.{OffsetDateTime, ZoneOffset}

object DoobieQuoteStore {
  def apply[F[_]: MonadCancelThrow](xa: Transactor[F]): QuoteStore[F] =
    new QuoteStore[F] {
      def save(quote: StoredQuote): F[Unit] =
        Statements.insert(rowOf(normalize(quote))).transact(xa).void

      def findLatest(orderId: OrderId): F[Option[StoredQuote]] =
        Statements.latest(orderId.value).transact(xa).map(_.map(toDomain))

      def findAll(orderId: OrderId): F[List[StoredQuote]] =
        Statements.all(orderId.value).transact(xa).map(_.map(toDomain))
    }

  final case class QuoteRow(
      orderId: String,
      address: String,
      zone: Option[String],
      weightKg: BigDecimal,
      orderAmount: BigDecimal,
      cost: Option[BigDecimal],
      reason: Option[String],
      createdAt: OffsetDateTime
  )

  private def normalize(quote: StoredQuote): StoredQuote =
    quote.copy(
      weightKg = Amounts.normalize(quote.weightKg),
      orderAmount = Amounts.normalize(quote.orderAmount),
      cost = quote.cost.map(Amounts.normalize)
    )

  private def rowOf(quote: StoredQuote): QuoteRow =
    QuoteRow(
      orderId = quote.orderId.value,
      address = quote.address.value,
      zone = quote.zone.map(_.code),
      weightKg = quote.weightKg,
      orderAmount = quote.orderAmount,
      cost = quote.cost,
      reason = quote.reason.map(_.code),
      createdAt = OffsetDateTime.ofInstant(quote.createdAt, ZoneOffset.UTC)
    )

  private def toDomain(row: QuoteRow): StoredQuote =
    StoredQuote(
      orderId = OrderId(row.orderId),
      address = Address(row.address),
      zone = row.zone.map(code =>
        DeliveryZone
          .fromCode(code)
          .getOrElse(throw new IllegalStateException(s"В хранилище неизвестная зона: $code"))
      ),
      weightKg = Amounts.normalize(row.weightKg),
      orderAmount = Amounts.normalize(row.orderAmount),
      cost = row.cost.map(Amounts.normalize),
      reason = row.reason.map(code =>
        RefusalReason
          .fromCode(code)
          .getOrElse(throw new IllegalStateException(s"В хранилище неизвестная причина: $code"))
      ),
      createdAt = row.createdAt.toInstant
    )

  private object Statements {
    def insert(row: QuoteRow): ConnectionIO[Int] =
      sql"""
        INSERT INTO delivery_quote (
          order_id, address, zone, weight_kg, order_amount, cost, reason, created_at
        ) VALUES (
          ${row.orderId},
          ${row.address},
          ${row.zone},
          ${row.weightKg},
          ${row.orderAmount},
          ${row.cost},
          ${row.reason},
          ${row.createdAt}
        )
      """.update.run

    def latest(orderId: String): ConnectionIO[Option[QuoteRow]] =
      select(orderId, "ORDER BY id DESC LIMIT 1").option

    def all(orderId: String): ConnectionIO[List[QuoteRow]] =
      select(orderId, "ORDER BY id ASC").to[List]

    private def select(orderId: String, tail: String): Query0[QuoteRow] =
      (fr"""
        SELECT order_id, address, zone, weight_kg, order_amount, cost, reason, created_at
        FROM delivery_quote
        WHERE order_id = $orderId
      """ ++ Fragment.const(tail)).query[QuoteRow]
  }
}
