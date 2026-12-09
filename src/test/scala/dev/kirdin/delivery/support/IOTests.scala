package dev.kirdin.delivery.support

import cats.effect.unsafe.implicits.global
import cats.effect.IO
import org.scalatest.Suite

/** Запуск IO прямо в теле синхронного теста ScalaTest: проверкой считается результат, а не сам эффект. */
trait IOTests { self: Suite =>

  protected implicit final class RunIO[A](private val io: IO[A]) {
    def runIO: A = io.unsafeRunSync()
  }
}
