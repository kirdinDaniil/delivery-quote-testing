package dev.kirdin.delivery.support

import dev.kirdin.delivery.domain._

import java.time.Instant

/** Типовые данные. В тесте меняется только то, что относится к проверяемому правилу. */
object Samples {
  val orderId: String = "A-1"
  val address: String = "Москва, Тверская 12"

  /** Время на часах сервиса во время теста. */
  val now: Instant = Instant.parse("2026-12-09T12:00:00Z")

  def item(
      sku: String,
      price: BigDecimal,
      weightKg: BigDecimal,
      category: Option[ItemCategory]
  ): SubmittedItem =
    SubmittedItem(Sku(sku), price, weightKg, category)

  def standard(sku: String, price: BigDecimal, weightKg: BigDecimal): SubmittedItem =
    item(sku, price, weightKg, Some(ItemCategory.Standard))

  def pickupOnly(sku: String, price: BigDecimal, weightKg: BigDecimal): SubmittedItem =
    item(sku, price, weightKg, Some(ItemCategory.PickupOnly))

  def request(
      orderId: String = orderId,
      address: String = address,
      items: List[SubmittedItem] = List(standard("SKU-1", BigDecimal(1000), BigDecimal(4)))
  ): QuoteRequest =
    QuoteRequest(OrderId(orderId), Address(address), items)

  /** Запрос, который проходит все проверки: одна позиция на 1000 за 4 кг. */
  val validRequest: QuoteRequest = request()

  /** Тело HTTP-запроса с одной позицией в виде JSON, который присылает клиент. */
  def json(
      orderId: String = orderId,
      address: String = address,
      price: Int = 1000,
      weightKg: Int = 4,
      category: String = "STANDARD"
  ): String =
    s"""{"orderId":"$orderId","address":"$address","items":[""" +
      s"""{"sku":"SKU-1","price":$price,"weightKg":$weightKg,"category":"$category"}]}"""

  /** Тот же запрос, что validRequest, в виде JSON. */
  val validJson: String = json()
}
