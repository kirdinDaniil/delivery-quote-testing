package dev.kirdin.delivery

import cats.effect.{IO, IOApp}
import dev.kirdin.delivery.app.{AppConfig, DeliveryApp}

object Main extends IOApp.Simple {
  def run: IO[Unit] =
    DeliveryApp.serve(AppConfig.fromEnv).use(_ => IO.never)
}
