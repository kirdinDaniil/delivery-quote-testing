package dev.kirdin.delivery.support

import cats.effect.IO
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres

import java.sql.{Connection, DriverManager}
import java.util.UUID

/** Настоящий PostgreSQL для системных тестов. Запускается на свободном порту из бинарников в зависимостях, Docker не нужен. */
final class EmbeddedDatabase(port: Int) {
  val user: String = "postgres"
  val password: String = "postgres"

  /** Пустая база с уникальным именем. Схему в ней создаёт сама система, тест её не готовит. Возвращает имя базы. */
  def freshDatabase(): IO[String] = {
    val name = "t_" + UUID.randomUUID().toString.replace("-", "")

    execute("postgres", s"""CREATE DATABASE "$name"""").as(name)
  }

  def jdbcUrl(database: String): String =
    s"jdbc:postgresql://127.0.0.1:$port/$database"

  /** SQL напрямую через JDBC, минуя код сервиса: тест видит базу своими глазами. */
  def execute(database: String, sql: String): IO[Unit] =
    withConnection(database) { connection =>
      connection.createStatement().execute(sql)
      ()
    }

  /** Строки запроса; NULL приходит как None. Числа PostgreSQL отдаёт текстом с масштабом колонки. */
  def rows(database: String, sql: String): IO[List[Map[String, Option[String]]]] =
    withConnection(database) { connection =>
      val statement = connection.createStatement()
      val result = statement.executeQuery(sql)
      val columns = (1 to result.getMetaData.getColumnCount).map(result.getMetaData.getColumnName).toList

      val buffer = List.newBuilder[Map[String, Option[String]]]
      while (result.next()) buffer += columns.map(column => column -> Option(result.getString(column))).toMap
      buffer.result()
    }

  private def withConnection[A](database: String)(body: Connection => A): IO[A] =
    IO.blocking(DriverManager.getConnection(jdbcUrl(database), user, password))
      .bracket(connection => IO.blocking(body(connection)))(connection => IO.blocking(connection.close()))
}

object EmbeddedDatabase {
  /** Один сервер на весь запуск тестов. Останавливается вместе с JVM. */
  lazy val shared: EmbeddedDatabase = {
    val postgres = EmbeddedPostgres.builder().setCleanDataDirectory(true).start()
    new EmbeddedDatabase(postgres.getPort)
  }
}
