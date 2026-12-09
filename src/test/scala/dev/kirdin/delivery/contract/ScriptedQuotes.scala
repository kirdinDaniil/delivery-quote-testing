package dev.kirdin.delivery.contract

import cats.effect.IO
import cats.effect.kernel.Ref
import dev.kirdin.delivery.algebra.DeliveryQuotes
import dev.kirdin.delivery.domain._

/** Сервис, который отвечает заготовленным результатом. Здесь проверяется оформление ответа HTTP-слоем, а не расчёт. */
final class ScriptedQuotes(outcome: QuoteOutcome, stored: Option[StoredQuote] = None) extends DeliveryQuotes[IO] {
  private val requests = Ref.unsafe[IO, List[QuoteRequest]](Nil)

  def calculate(request: QuoteRequest): IO[QuoteOutcome] =
    requests.update(_ :+ request).as(outcome)

  def latest(orderId: OrderId): IO[Option[StoredQuote]] =
    IO.pure(stored)

  def asked: IO[List[QuoteRequest]] =
    requests.get
}
