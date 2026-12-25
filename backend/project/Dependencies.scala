import sbt.*

object Dependencies {
  object Versions {
    val catsEffect              = "3.7.1"
    val catsEffectScalaTest     = "1.8.0"
    val circe                   = "0.14.17"
    val ciris                   = "3.15.2"
    val doobie                  = "1.0.0-RC14"
    val flyway                  = "13.12.2"
    val fs2                     = "3.6.1"
    val fs2DataCsv              = "1.4.1"
    val http4s                  = "0.23.39"
    val iron                    = "3.4.1"
    val jwtScala                = "12.0.0"
    val log4Cats                = "2.8.0"
    val logBack                 = "1.6.8"
    val mouse                   = "1.2.1"
    val postgres                = "42.5.4"
    val scalaTest               = "3.2.20"
    val scalaTestPlusScalaCheck = "3.2.20.0"
    val tapir                   = "1.14.2"
    val tsec                    = "0.6.0"
    val http4sPrometheusMetrics = "0.25.0"
    val prometheusClient        = "0.16.0"
    val scalaMock               = "7.6.3"
    val sentry                  = "8.67.0"
  }

  // noinspection TypeAnnotation
  object Bundles {
    val catsEffect = Seq(
      "org.typelevel" %% "cats-effect" % Versions.catsEffect
    )

    val fs2 = Seq(
      "co.fs2" %% "fs2-core" % Versions.fs2,
      "co.fs2" %% "fs2-io"   % Versions.fs2
    )

    val logging = Seq(
      "ch.qos.logback" % "logback-classic" % Versions.logBack,
      "org.typelevel" %% "log4cats-slf4j"  % Versions.log4Cats
    )

    val ciris = Seq(
      "is.cir" %% "ciris" % Versions.ciris
    )

    val http4sCore = Seq(
      "org.http4s" %% "http4s-core" % Versions.http4s
    )

    val http4sServer = Seq(
      "org.http4s" %% "http4s-ember-server" % Versions.http4s,
      "org.http4s" %% "http4s-dsl"          % Versions.http4s
    )

    lazy val http4s = Seq(
      "org.http4s"         %% "http4s-ember-server" % Versions.http4s,
      "org.http4s"         %% "http4s-ember-client" % Versions.http4s,
      "org.http4s"         %% "http4s-circe"        % Versions.http4s,
      "org.http4s"         %% "http4s-dsl"          % Versions.http4s,
      "io.github.jmcardon" %% "tsec-http4s"         % Versions.tsec
    )

    lazy val httpClient = Seq(
      "org.http4s" %% "http4s-ember-client" % Versions.http4s,
      "org.http4s" %% "http4s-circe"        % Versions.http4s,
      "org.http4s" %% "http4s-dsl"          % Versions.http4s
    )

    lazy val circe = Seq(
      "io.circe" %% "circe-core"    % Versions.circe,
      "io.circe" %% "circe-parser"  % Versions.circe,
      "io.circe" %% "circe-generic" % Versions.circe
    )

    lazy val circeYaml: ModuleID = "io.circe" %% "circe-yaml" % "0.16.1"

    lazy val jwtScala = Seq(
      "com.github.jwt-scala" %% "jwt-core"  % Versions.jwtScala,
      "com.github.jwt-scala" %% "jwt-circe" % Versions.jwtScala
    )

    lazy val scalaTest = Seq(
      "org.scalatest"     %% "scalatest-flatspec"            % Versions.scalaTest,
      "org.scalatest"     %% "scalatest-shouldmatchers"      % Versions.scalaTest,
      "org.scalatestplus" %% "scalacheck-1-19"               % Versions.scalaTestPlusScalaCheck,
      "org.typelevel"     %% "cats-effect-testing-scalatest" % Versions.catsEffectScalaTest,
      "org.scalamock"     %% "scalamock-scalatest"           % Versions.scalaMock
    )

    lazy val flyway = Seq(
      "org.flywaydb" % "flyway-core"                % Versions.flyway,
      "org.flywaydb" % "flyway-database-postgresql" % Versions.flyway
    )

    lazy val postgres: ModuleID = "org.postgresql" % "postgresql" % Versions.postgres

    lazy val doobie = Seq(
      "org.typelevel" %% "doobie-core"           % Versions.doobie,
      "org.typelevel" %% "doobie-postgres"       % Versions.doobie,
      "org.typelevel" %% "doobie-hikari"         % Versions.doobie,
      "org.typelevel" %% "doobie-postgres-circe" % Versions.doobie
    )

    val tsecPassword = Seq(
      "io.github.jmcardon" %% "tsec-password" % Versions.tsec
    )

    val scalaBcrypt = Seq(
      "com.github.t3hnar" %% "scala-bcrypt" % "4.3.0"
    ).map(_.cross(CrossVersion.for3Use2_13))

    val iron = Seq(
      "io.github.iltotore" %% "iron"       % Versions.iron,
      "io.github.iltotore" %% "iron-cats"  % Versions.iron,
      "io.github.iltotore" %% "iron-circe" % Versions.iron
    )

    val prometheusMetrics: ModuleID =
      "org.http4s" %% "http4s-prometheus-metrics" % Versions.http4sPrometheusMetrics

    val prometheusClient: ModuleID =
      "io.prometheus" % "prometheus-metrics-core" % "1.10.0"

    val prometheusJvmMetrics: ModuleID =
      "io.prometheus" % "prometheus-metrics-instrumentation-jvm" % "1.10.0"

    val tapir = Seq(
      "com.softwaremill.sttp.tapir" %% "tapir-http4s-server"     % Versions.tapir,
      "com.softwaremill.sttp.tapir" %% "tapir-json-circe"        % Versions.tapir,
      "com.softwaremill.sttp.tapir" %% "tapir-openapi-docs"      % Versions.tapir,
      "com.softwaremill.sttp.tapir" %% "tapir-swagger-ui-bundle" % Versions.tapir,
      "com.softwaremill.sttp.tapir" %% "tapir-iron"              % Versions.tapir
    )

    val tapirPrometheusMetrics: ModuleID =
      "com.softwaremill.sttp.tapir" %% "tapir-prometheus-metrics" % Versions.tapir

    val tapirServer: ModuleID =
      "com.softwaremill.sttp.tapir" %% "tapir-server" % Versions.tapir

    val tapirTest = Seq(
      "com.softwaremill.sttp.tapir"   %% "tapir-sttp-stub-server" % Versions.tapir,
      "com.softwaremill.sttp.client3" %% "cats"                   % "3.11.0"
    )

    val smtp = Seq(
      "org.eclipse.angus" % "angus-mail" % "2.0.3"
    )

    val sentry = Seq(
      "io.sentry" % "sentry"         % Versions.sentry,
      "io.sentry" % "sentry-logback" % Versions.sentry
    )

  }
}
