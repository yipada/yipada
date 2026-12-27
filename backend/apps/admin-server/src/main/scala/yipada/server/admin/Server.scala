package yipada.server.admin

import cats.effect.*
import io.prometheus.metrics.instrumentation.jvm.JvmMetrics
import io.sentry.Sentry
import org.http4s.HttpRoutes
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.server.middleware.CORS
import org.http4s.server.{Router, Server}
import org.typelevel.doobie.implicits.*
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.slf4j.Slf4jLogger
import sttp.tapir.server.http4s.{Http4sServerInterpreter, Http4sServerOptions}
import sttp.tapir.server.metrics.prometheus.PrometheusMetrics as TapirPrometheusMetrics
import sttp.tapir.swagger.bundle.SwaggerInterpreter
import yipada.admin.auth.*
import yipada.admin.db.psql.{UsageMetricsRepoPsql as AdminUsageMetricsRepoPsql, *}
import yipada.admin.email.{EmailService, NoopEmailService, SmtpEmailService}
import yipada.admin.events.{
  EventDeliveryWorker,
  EventFanoutWorker,
  HttpWebhookEventDeliverySender,
  SlackIncomingWebhookSender,
}
import yipada.admin.http.*
import yipada.admin.http.server.*
import yipada.core.EncryptionService
import yipada.db.PostgresDatabase
import yipada.http.server.ServerUtils
import yipada.http.{RateLimitMiddleware, RateLimiter, SecurityHeadersMiddleware, SentryMiddleware}
import yipada.metrics.TapirMetricLabels

import java.util.UUID
import scala.concurrent.duration.FiniteDuration

object Server extends IOApp.Simple {

  private def swaggerRoutes: HttpRoutes[IO] =
    Http4sServerInterpreter[IO]().toRoutes(
      SwaggerInterpreter().fromEndpoints[IO](
        OpenApiDocs.allEndpoints,
        "Yipada Admin API",
        "1.0.0",
      )
    )

  private def workerLoop(
      name: String,
      interval: FiniteDuration,
  )(runCycle: IO[Int])(using logger: Logger[IO]): IO[Unit] =
    (runCycle.attempt.flatMap {
      case Left(error) =>
        logger.error(error)(s"$name cycle failed")
      case Right(_) =>
        IO.unit
    } >> IO.sleep(interval)).foreverM

  override def run: IO[Unit] = {
    val server: Resource[IO, Server] = for {
      logger <- Resource.eval(Slf4jLogger.create[IO])
      given Logger[IO] = logger
      _ <- Resource.eval(logger.info("Yipada server starting..."))
      // Webhook delivery validates a host's addresses and then connects. Keeping resolved addresses in the JVM cache
      // for a short, fixed time means the connection uses the addresses that were just validated (DNS rebinding).
      _   <- Resource.eval(IO.blocking(java.security.Security.setProperty("networkaddress.cache.ttl", "30")))
      cfg <- Resource.eval(Config.appConfig.load[IO])
      _   <- Resource.eval(logger.info(s"Auth mode: ${cfg.auth.mode}"))

      // Initialize Sentry if SENTRY_DSN is set
      _ <- Resource.eval(IO.whenA(cfg.sentry.enabled)(IO(Sentry.init())))

      encryptionService = EncryptionService.fromKey(cfg.encryptionKey)

      xaIO <- PostgresDatabase.migrate[IO](cfg.database)

      readinessCheck = sql"SELECT 1".query[Int].unique.transact(xaIO).as(true).handleError(_ => false)

      // HTTP client for OIDC communication
      httpClient <- EmberClientBuilder.default[IO].withMaxResponseHeaderSize(16384).build

      // Create repos and permission service
      groupPermissionRepo = GroupPermissionRepoPsql()
      orgMemberRepo       = OrgMemberRepoPsql()
      permissionService <- Resource.eval(
        PermissionService[IO](groupPermissionRepo, orgMemberRepo, xaIO.trans)
      )

      // Event delivery workers
      workerId <- Resource.eval(IO.delay(s"admin-${UUID.randomUUID().toString.take(8)}"))
      _        <- {
        val outboxRepo = EventOutboxRepoPsql(
          defaultFanoutWorkerId = s"$workerId-fanout",
          defaultFanoutLeaseSecs = cfg.events.deliveryLeaseSeconds,
        )
        val destinationRepo = EventDestinationRepoPsql(encryptionService)
        val deliveryRepo    = EventDeliveryRepoPsql(encryptionService)
        val slackSender     =
          new SlackIncomingWebhookSender[IO](httpClient, Some(cfg.email.frontendUrl), cfg.webhooksAllowLocalUrls)
        val sender       = new HttpWebhookEventDeliverySender[IO](httpClient, slackSender, cfg.webhooksAllowLocalUrls)
        val fanoutWorker = new EventFanoutWorker[IO](
          outboxRepo,
          destinationRepo,
          deliveryRepo,
          xaIO.trans,
        )
        val deliveryWorker = new EventDeliveryWorker[IO](
          deliveryRepo,
          sender,
          xaIO.trans,
          maxParallelism = cfg.events.deliveryMaxParallelism,
        )
        if cfg.events.enabled then
          for {
            _ <- Resource.eval(logger.info("Event delivery workers enabled"))
            _ <- workerLoop("event-fanout", cfg.events.fanoutPollInterval) {
              fanoutWorker.runOnce(cfg.events.fanoutBatchSize)
            }.background
            _ <- workerLoop("event-delivery", cfg.events.deliveryPollInterval) {
              deliveryWorker.runOnce(
                batchSize = cfg.events.deliveryBatchSize,
                workerId = s"$workerId-delivery",
                leaseSeconds = cfg.events.deliveryLeaseSeconds,
              )
            }.background
          } yield ()
        else Resource.eval(logger.info("Event delivery workers disabled (EVENTS_ENABLED=false)"))
      }

      // Prometheus metrics setup
      tapirMetrics <- Resource.eval(
        IO(TapirPrometheusMetrics.default[IO](labels = TapirMetricLabels.defaultWithStatusCode))
      )
      _ <- Resource.eval(IO(JvmMetrics.builder().register(tapirMetrics.registry)))
      serverOptions = Http4sServerOptions
        .customiseInterceptors[IO]
        .metricsInterceptor(tapirMetrics.metricsInterceptor())
        .options

      usageMetricsRepoAdmin = AdminUsageMetricsRepoPsql()

      // OAuth state service for CSRF protection
      oauthStateService <- Resource.eval(OAuthStateService.create[IO](cfg.auth.jwtSecret.value))

      emailService: EmailService[IO] = cfg.smtp match {
        case Some(smtpConfig) => new SmtpEmailService[IO](smtpConfig)
        case None             => NoopEmailService[IO]
      }
      _ <- Resource.eval(
        if cfg.smtp.isDefined then logger.info("Email service: SMTP")
        else logger.warn("Email service disabled (no SMTP_HOST): emails are only written to the log")
      )

      _ <- Resource.eval(
        if cfg.slack.isDefined then logger.info("Slack OAuth enabled")
        else logger.info("Slack OAuth disabled (no SLACK_CLIENT_ID)")
      )

      adminRoutesConfig = AdminRoutesConfig(
        auth = AdminRoutesConfig.AuthConfig(
          mode = cfg.auth.mode,
          jwtSecret = cfg.auth.jwtSecret.value,
          sessionTtl = cfg.auth.sessionTtl,
          refreshTokenTtl = cfg.auth.refreshTokenTtl,
          secureCookies = cfg.auth.secureCookies,
          cookieDomain = cfg.auth.cookieDomain,
          oidc = cfg.auth.oidc,
        ),
        email = AdminRoutesConfig.EmailConfig(
          frontendUrl = cfg.email.frontendUrl
        ),
        slack = cfg.slack,
      )

      maybeDocsRoutes = if cfg.server.enableDocs then swaggerRoutes else HttpRoutes.empty[IO]
      router          = Router[IO](
        "/" -> AdminRouteBuilder.build(
          adminRoutesConfig,
          xaIO.trans,
          httpClient,
          permissionService,
          oauthStateService,
          emailService,
          serverOptions,
          usageMetricsRepoAdmin,
          allowLocalUrls = cfg.webhooksAllowLocalUrls,
          encryptionService = encryptionService,
        ),
        "/" -> maybeDocsRoutes,
        "/" -> ServerUtils.healthRoutes(readinessCheck),
      )

      // CORS configuration for cross-origin requests
      allowedOrigins = cfg.cors.allowedOrigins.map(_.toLowerCase).toSet
      _ <- Resource.eval(logger.info(s"CORS allowed origins: $allowedOrigins"))

      // Rate limiting (per IP for admin)
      adminLimiter <- RateLimiter
        .create[IO](cfg.rateLimit.adminMaxTokens.toDouble, cfg.rateLimit.adminRefillRate.toDouble)

      // Apply CORS with origin checking and credentials
      rateLimitMiddleware = RateLimitMiddleware[IO](adminLimiter, adminLimiter)
      unlimitedApp        = SentryMiddleware(ServerUtils.logging(router, logger))
      baseApp             = if cfg.rateLimit.enabled then rateLimitMiddleware(unlimitedApp) else unlimitedApp
      httpApp             = CORS.policy.withAllowOriginHost { host =>
        val originStr =
          s"${host.scheme.value}://${host.host.value}${host.port.map(p => s":$p").getOrElse("")}".toLowerCase
        allowedOrigins.contains(originStr)
      }
        .withAllowCredentials(true)
        .withAllowMethodsIn(
          Set(
            org.http4s.Method.GET,
            org.http4s.Method.POST,
            org.http4s.Method.PUT,
            org.http4s.Method.DELETE,
            org.http4s.Method.OPTIONS,
          )
        )
        .withAllowHeadersIn(
          Set(
            org.typelevel.ci.CIString("Content-Type"),
            org.typelevel.ci.CIString("Authorization"),
            org.typelevel.ci.CIString("X-API-Key"),
            org.typelevel.ci.CIString("X-Yipada-SDK"),
            org.typelevel.ci.CIString("X-Yipada-Runtime"),
            org.typelevel.ci.CIString("X-Yipada-OS"),
            org.typelevel.ci.CIString("X-Yipada-Features"),
          )
        )
        .httpApp(SecurityHeadersMiddleware(baseApp))

      server <- ServerUtils.buildEmberServer(cfg.server.host, cfg.server.port, httpApp)

      // Tapir metrics endpoint
      metricsRoutes = Http4sServerInterpreter[IO]().toRoutes(tapirMetrics.metricsEndpoint)

      // Internal metrics server on port 9090
      _ <- ServerUtils.buildEmberServer(
        cfg.server.metricsHost,
        cfg.server.metricsPort,
        Router("/" -> metricsRoutes).orNotFound,
      )

      _ <- Resource.eval(logger.info("Yipada server started."))
    } yield server
    server.useForever.handleErrorWith { error =>
      IO(Sentry.captureException(error)) *>
        IO.consoleForIO.errorln(s"Fatal error: ${error.getMessage}") *>
        IO.raiseError(error)
    }
  }
}
