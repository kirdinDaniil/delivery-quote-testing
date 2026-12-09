package dev.kirdin.delivery.support

import io.circe.Json
import io.circe.parser.parse
import io.circe.yaml.parser.{parse => parseYaml}

/** JSON, записанный в тесте текстом: ожидаемый ответ не зависит от кодировщиков сервиса. */
object JsonText {
  def json(text: String): Json =
    parse(text).fold(failure => throw new IllegalArgumentException(s"В тесте записан не JSON: $text", failure), identity)

  /** YAML из ответа сервиса как JSON: документ OpenAPI проверяется по полям, а не текстом. */
  def yaml(text: String): Json =
    parseYaml(text).fold(failure => throw new AssertionError(s"Ответ не YAML: $text", failure), identity)
}
