ThisBuild / scalaVersion := "2.13.16"
ThisBuild / organization := "dev.kirdin"
ThisBuild / version := "0.1.0"

val catsEffectVersion = "3.5.7"
val http4sVersion = "0.23.30"
val tapirVersion = "1.11.13"
val circeVersion = "0.14.10"
val circeYamlVersion = "0.15.1"
val doobieVersion = "1.0.0-RC5"
val flywayVersion = "10.21.0"
val postgresVersion = "42.7.5"
val embeddedPostgresVersion = "1.3.1"
val embeddedPostgresBinariesVersion = "16.2.0"
val scalaTestVersion = "3.2.19"
val scalaCheckVersion = "1.18.0"
val munitVersion = "1.0.4"
val munitScalaCheckVersion = "1.0.0"
val logbackVersion = "1.5.16"

lazy val root = (project in file("."))
  .settings(
    name := "delivery-quote",
    scalacOptions ++= Seq(
      "-encoding",
      "UTF-8",
      "-deprecation",
      "-feature",
      "-unchecked",
      "-language:higherKinds"
    ),
    libraryDependencies ++= Seq(
      "org.typelevel" %% "cats-effect" % catsEffectVersion,
      "org.http4s" %% "http4s-ember-server" % http4sVersion,
      "org.http4s" %% "http4s-ember-client" % http4sVersion,
      "org.http4s" %% "http4s-circe" % http4sVersion,
      "com.softwaremill.sttp.tapir" %% "tapir-http4s-server" % tapirVersion,
      "com.softwaremill.sttp.tapir" %% "tapir-json-circe" % tapirVersion,
      "com.softwaremill.sttp.tapir" %% "tapir-swagger-ui-bundle" % tapirVersion,
      "io.circe" %% "circe-generic" % circeVersion,
      "org.tpolecat" %% "doobie-core" % doobieVersion,
      "org.tpolecat" %% "doobie-postgres" % doobieVersion,
      "org.flywaydb" % "flyway-core" % flywayVersion,
      "org.flywaydb" % "flyway-database-postgresql" % flywayVersion,
      "org.postgresql" % "postgresql" % postgresVersion,
      "ch.qos.logback" % "logback-classic" % logbackVersion,
      "org.scalatest" %% "scalatest" % scalaTestVersion % Test,
      "org.scalacheck" %% "scalacheck" % scalaCheckVersion % Test,
      "io.circe" %% "circe-yaml" % circeYamlVersion % Test,
      "org.scalameta" %% "munit" % munitVersion % Test,
      "org.scalameta" %% "munit-scalacheck" % munitScalaCheckVersion % Test,
      "io.zonky.test" % "embedded-postgres" % embeddedPostgresVersion % Test,
      "io.zonky.test.postgres" % "embedded-postgres-binaries-windows-amd64" % embeddedPostgresBinariesVersion % Test,
      "io.zonky.test.postgres" % "embedded-postgres-binaries-linux-amd64" % embeddedPostgresBinariesVersion % Test,
      "io.zonky.test.postgres" % "embedded-postgres-binaries-darwin-arm64v8" % embeddedPostgresBinariesVersion % Test
    ),
    Test / fork := true,
    Test / parallelExecution := false,
    Test / javaOptions ++= Seq("-Dfile.encoding=UTF-8", "-Xmx1536m") ++
      (for (key <- Seq("stdout.encoding", "stderr.encoding"); value <- Option(System.getProperty(key)))
        yield s"-D$key=$value"),
    testFrameworks += new TestFramework("munit.Framework")
  )
