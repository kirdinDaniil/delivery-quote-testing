package dev.kirdin.delivery.support

import io.circe.Json
import io.circe.parser.parse

/** JSON, записанный в тесте текстом: ожидаемый ответ не зависит от кодировщиков сервиса. */
object JsonText {
  def json(text: String): Json =
    parse(text).fold(failure => throw new IllegalArgumentException(s"В тесте записан не JSON: $text", failure), identity)
}
