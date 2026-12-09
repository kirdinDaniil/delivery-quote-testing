package dev.kirdin.delivery.app

import cats.effect.{IO, Resource}
import com.comcast.ip4s._
import dev.kirdin.delivery.algebra.DeliveryQuotes
import dev.kirdin.delivery.api.DeliveryHttp
import dev.kirdin.delivery.geo.HttpGeoClient
import dev.kirdin.delivery.service.LiveDeliveryQuotes
import dev.kirdin.delivery.store.DoobieQuoteStore
import doobie.Transactor
import doobie.util.log.LogHandler
import org.flywaydb.core.Flyway
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.ember.server.EmberServerBuilder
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

  def quotes(config: AppConfig, client: Client[IO], xa: Transactor[IO]): DeliveryQuotes[IO] =
    LiveDeliveryQuotes[IO](
      HttpGeoClient[IO](client, config.geoBaseUri, config.geoTimeout),
      DoobieQuoteStore[IO](xa)
    )

  def serve(config: AppConfig): Resource[IO, Server] =
    for {
      _ <- Resource.eval(migrate(config))
      xa = transactor(config)
      client <- EmberClientBuilder.default[IO].build
      http <- server(config.port, quotes(config, client, xa))
    } yield http

  def server(port: Int, quotes: DeliveryQuotes[IO]): Resource[IO, Server] =
    EmberServerBuilder
      .default[IO]
      .withHost(host"0.0.0.0")
      .withPort(Port.fromInt(port).getOrElse(port"8080"))
      .withHttpApp(DeliveryHttp.routes[IO](quotes).orNotFound)
      .withShutdownTimeout(2.seconds)
      .build
}
