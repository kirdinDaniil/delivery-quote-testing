package dev.kirdin.delivery.app

import cats.effect.{IO, Resource}
import doobie.Transactor
import doobie.util.log.LogHandler
import org.flywaydb.core.Flyway
import org.http4s.server.Server
import org.http4s.Uri

import scala.concurrent.duration._

final case class AppConfig(
    port: Int,
    jdbcUrl: String,
    jdbcUser: String,
    jdbcPassword: String,
    geoBaseUri: Uri,
    geoTimeout: FiniteDuration
)

object AppConfig {
  def fromEnv: AppConfig =
    AppConfig(
      port = sys.env.getOrElse("HTTP_PORT", "8080").toInt,
      jdbcUrl = sys.env.getOrElse("JDBC_URL", "jdbc:postgresql://localhost:5432/delivery"),
      jdbcUser = sys.env.getOrElse("JDBC_USER", "postgres"),
      jdbcPassword = sys.env.getOrElse("JDBC_PASSWORD", "postgres"),
      geoBaseUri = Uri.unsafeFromString(sys.env.getOrElse("GEO_BASE_URI", "http://localhost:8090")),
      geoTimeout = sys.env.getOrElse("GEO_TIMEOUT_MS", "5000").toLong.millis
    )
}

object DeliveryApp {
  def migrate(config: AppConfig): IO[Unit] =
    IO.blocking {
      Flyway
        .configure()
        .dataSource(config.jdbcUrl, config.jdbcUser, config.jdbcPassword)
        .locations("classpath:db/migration")
        .load()
        .migrate()
    }.void

  def transactor(config: AppConfig): Transactor[IO] =
    Transactor.fromDriverManager[IO](
      driver = "org.postgresql.Driver",
      url = config.jdbcUrl,
      user = config.jdbcUser,
      password = config.jdbcPassword,
      logHandler = None: Option[LogHandler[IO]]
    )

  def serve(config: AppConfig): Resource[IO, Server] = ???
}
