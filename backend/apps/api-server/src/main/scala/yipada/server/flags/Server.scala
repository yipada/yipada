package yipada.server.flags

import cats.effect.*
import io.sentry.Sentry
import org.http4s.HttpRoutes
import org.http4s.server.middleware.CORS
import org.http4s.server.{Router, Server}
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.slf4j.Slf4jLogger
import sttp.tapir.server.http4s.Http4sServerInterpreter
import sttp.tapir.swagger.bundle.SwaggerInterpreter
import yipada.db.PostgresDatabase
import yipada.flag.http.OpenApiDocs
import yipada.flag.server.FlagEvalResources
import yipada.http.server.ServerUtils
import yipada.http.{RateLimitMiddleware, RateLimiter, SecurityHeadersMiddleware, SentryMiddleware}

object Server extends IOApp.Simple {

  private def swaggerRoutes: HttpRoutes[IO] =
    Http4sServerInterpreter[IO]().toRoutes(
      SwaggerInterpreter().fromEndpoints[IO](
        OpenApiDocs.allEndpoints,
        "Yipada Flag Evaluation API",
        "1.0.0",
      )
    )

  override def run: IO[Unit] = {
    val server: Resource[IO, Server] = for {
      logger <- Resource.eval(Slf4jLogger.create[IO])
      given Logger[IO] = logger
      _ <- Resource.eval(logger.info("Flag Server starting..."))

      cfg <- Resource.eval(Config.appConfig.load[IO])
      _   <- Resource.eval(IO.whenA(cfg.sentry.enabled)(IO(Sentry.init())))

      xaIO <- PostgresDatabase.noOp[IO](cfg.database)
      // Separate from the pool above: LISTEN is session state and must not run through a
      // transaction-mode pooler. Set LISTEN_DATABASE_URL to a direct endpoint in environments
      // where DATABASE_URL points at pgbouncer.
      listenConnection = PostgresDatabase.dedicatedConnection[IO](cfg.listenDatabase)
      flagEval <- FlagEvalResources.build(xaIO, listenConnection)

      docsRoutes = if cfg.server.enableDocs then swaggerRoutes else HttpRoutes.empty[IO]
      router     = Router[IO](
        "/" -> flagEval.flagRoutes,
        "/" -> flagEval.healthRoutes,
        "/" -> docsRoutes,
      )

      // Rate limiting (per API key for flag eval)
      flagLimiter <- RateLimiter
        .create[IO](cfg.rateLimit.flagEvalMaxTokens.toDouble, cfg.rateLimit.flagEvalRefillRate.toDouble)

      // CORS - allow all origins for browser-based SDKs
      rateLimitMiddleware = RateLimitMiddleware[IO](flagLimiter, flagLimiter)
      unlimitedApp        = SentryMiddleware(ServerUtils.logging(router, logger))
      rateLimited         = if cfg.rateLimit.enabled then rateLimitMiddleware(unlimitedApp) else unlimitedApp
      httpApp             = CORS.policy.withAllowOriginAll
        .withAllowCredentials(false)
        .withAllowMethodsAll
        .withAllowHeadersAll
        .httpApp(SecurityHeadersMiddleware(rateLimited))

      server <- ServerUtils.buildEmberServer(cfg.server.host, cfg.server.port, httpApp)

      // Internal metrics server on port 9090
      _ <- ServerUtils.buildEmberServer(
        cfg.server.metricsHost,
        cfg.server.metricsPort,
        Router("/" -> flagEval.metricsRoutes).orNotFound,
      )

      _ <- Resource.eval(logger.info(s"API Server started on ${cfg.server.host}:${cfg.server.port}"))
    } yield server

    server.useForever.handleErrorWith { error =>
      IO(Sentry.captureException(error)) *>
        IO.consoleForIO.errorln(s"Fatal error: ${error.getMessage}") *>
        IO.raiseError(error)
    }
  }
}
