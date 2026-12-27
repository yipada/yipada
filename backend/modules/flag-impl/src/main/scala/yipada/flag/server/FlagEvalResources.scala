package yipada.flag.server

import cats.effect.*
import io.prometheus.metrics.instrumentation.jvm.JvmMetrics
import org.http4s.HttpRoutes
import org.http4s.dsl.io.*
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.util.transactor.Transactor
import org.typelevel.log4cats.Logger
import sttp.tapir.server.http4s.{Http4sServerInterpreter, Http4sServerOptions}
import sttp.tapir.server.metrics.prometheus.PrometheusMetrics as TapirPrometheusMetrics
import yipada.flag.cache.InMemoryFlagCache
import yipada.flag.db.psql.{FlagRepoPsql, TelemetryRepoPsql, UsageMetricsRepoPsql}
import yipada.flag.http.endpoints.{FlagEventsServerEndpoints, OFREPServerEndpoints}
import yipada.flag.sync.{
  ApiKeyRotatedEvent,
  CacheSyncHealth,
  CacheSyncStatus,
  FlagChangeBroadcaster,
  FlagEvent,
  PeriodicFlagSync,
  PostgresListener,
  StaleSseConnectionCleanup,
}
import yipada.flag.{BatchedMetricsWriter, FlagService}
import yipada.metrics.{PrometheusBatchedFlushMetrics, PrometheusMetrics, TapirMetricLabels}

import java.sql.Connection
import scala.concurrent.duration.*

case class FlagEvalResources(
    flagRoutes: HttpRoutes[IO],
    healthRoutes: HttpRoutes[IO],
    tapirMetrics: TapirPrometheusMetrics[IO],
    serverOptions: Http4sServerOptions[IO],
    metricsRoutes: HttpRoutes[IO],
)

object FlagEvalResources {

  private def scheduleApiKeyExpiryInvalidation(
      event: FlagEvent,
      flagCache: InMemoryFlagCache[IO],
      logger: Logger[IO],
  ): IO[Unit] =
    event match {
      case ApiKeyRotatedEvent(envId, Some(validUntil), _) =>
        for {
          now <- IO.realTimeInstant
          _   <- {
            val millis  = java.time.Duration.between(now, validUntil).toMillis
            val waitFor =
              if millis <= 0 then IO.unit
              else IO.sleep(millis.millis)
            (waitFor >>
              logger.info(
                s"API key rotation grace period elapsed for environment $envId; invalidating cache"
              ) >>
              flagCache.invalidateEnvironment(envId)).start.void
          }
        } yield ()
      case _ => IO.unit
    }

  private val apiKeyLastUsedInterval = 5.minutes

  /**
   * @param xa
   *   pooled transactor for normal query traffic
   * @param listenConnection
   *   dedicated connection for PostgreSQL LISTEN; must be session-mode, i.e. not routed through a
   *   transaction-mode pooler
   */
  def build(xa: Transactor[IO], listenConnection: Resource[IO, Connection])(using
      logger: Logger[IO]
  ): Resource[IO, FlagEvalResources] = {
    val readinessCheck = sql"SELECT 1".query[Int].unique.transact(xa).as(true).handleError(_ => false)

    for {
      // Prometheus metrics setup
      tapirMetrics <- Resource.eval(
        IO(TapirPrometheusMetrics.default[IO](labels = TapirMetricLabels.defaultWithStatusCode))
      )
      _ <- Resource.eval(IO(JvmMetrics.builder().register(tapirMetrics.registry)))
      serverOptions = Http4sServerOptions
        .customiseInterceptors[IO]
        .metricsInterceptor(tapirMetrics.metricsInterceptor())
        .options
      metrics             = new PrometheusMetrics[IO](tapirMetrics.registry)
      batchedFlushMetrics = PrometheusBatchedFlushMetrics[IO](tapirMetrics.registry)

      // Repositories
      readModelRepo    = FlagRepoPsql()
      telemetryRepo    = TelemetryRepoPsql()
      usageMetricsRepo = UsageMetricsRepoPsql()

      // In-memory cache
      flagCache  <- Resource.eval(InMemoryFlagCache.create[IO])
      syncHealth <- Resource.eval(CacheSyncHealth.create[IO])

      // Loader function for lazy loading
      envLoader = (apiKey: String) =>
        (for {
          envOpt <- readModelRepo.getByApiKey(apiKey).transact(xa)
          _      <- syncHealth.markSuccess
        } yield envOpt).handleErrorWith { err =>
          syncHealth.markFailure(err) >> IO.raiseError(err)
        }

      // last_used_at must be recorded on cache hits too, so it is throttled per key rather than done in the loader
      lastKeyWrite <- Resource.eval(IO.ref(Map.empty[String, Long]))
      onApiKeyUsed = (apiKey: String) =>
        IO.monotonic.flatMap { now =>
          val nowMs = now.toMillis
          lastKeyWrite.modify { m =>
            if m.get(apiKey).exists(nowMs - _ < apiKeyLastUsedInterval.toMillis) then (m, false)
            else (m.updated(apiKey, nowMs), true)
          }.flatMap { shouldWrite =>
            if shouldWrite then
              readModelRepo
                .updateApiKeyLastUsed(apiKey)
                .transact(xa)
                .handleErrorWith(err => logger.warn(err)("Failed to update API key last_used_at"))
            else IO.unit
          }
        }

      // Batched metrics writer
      batchedWriter <- BatchedMetricsWriter.create(
        readModelRepo,
        telemetryRepo,
        usageMetricsRepo,
        xa.trans,
        batchedFlushMetrics,
      )
      sseMetricsCallbacks <- Resource.eval(batchedWriter.sseCallbacks(metrics))

      // Event broadcaster for SSE clients
      broadcaster <- Resource.eval(FlagChangeBroadcaster.create[IO])

      // Flag service and endpoints
      flagService = new FlagService[IO](
        flagCache,
        metrics,
        Some(envLoader),
        Some(batchedWriter.onEvaluation),
        Some(batchedWriter.onTelemetry),
        batchedWriter.onRequest,
        Some(onApiKeyUsed),
      )
      ofrepEndpoints = new OFREPServerEndpoints[IO](flagService).all
      sseEndpoints   = FlagEventsServerEndpoints[IO](broadcaster, flagCache, envLoader, sseMetricsCallbacks).all
      flagRoutes     = Http4sServerInterpreter[IO](serverOptions).toRoutes(ofrepEndpoints ++ sseEndpoints)

      // PostgreSQL LISTEN for targeted cache invalidation. This needs a dedicated session-mode
      // connection, not one from `xa`'s pool: see PostgresListener's scaladoc.
      pgListener = PostgresListener[IO](
        listenConnection,
        onEvent = event =>
          broadcaster.publish(event) >>
            scheduleApiKeyExpiryInvalidation(event, flagCache, logger),
        onInvalidate = envId =>
          logger.debug(s"Invalidating environment $envId from cache") >>
            flagCache.invalidateEnvironment(envId),
      )
      _ <- pgListener.runForever.background

      // Periodic full reload as fallback
      periodicSync = PeriodicFlagSync[IO](readModelRepo, flagCache, xa, syncHealth)
      _ <- periodicSync.runForever.background

      // Background job to clean up stale SSE connections
      staleSseCleanup = StaleSseConnectionCleanup[IO](usageMetricsRepo, xa)
      _ <- staleSseCleanup.runForever.background

      // Cache-aware health routes
      healthRoutes = HttpRoutes.of[IO] {
        case GET -> Root / "live" =>
          Ok("live")
        case GET -> Root / "health" =>
          for {
            cacheEntries <- flagCache.cachedEnvironmentCount
            status       <- syncHealth.status(cacheEntries)
            response     <- status match {
              case CacheSyncStatus.Healthy     => Ok("healthy")
              case CacheSyncStatus.Degraded    => Ok("degraded")
              case CacheSyncStatus.Unavailable => ServiceUnavailable("unavailable")
            }
          } yield response
        case GET -> Root / "ready" =>
          readinessCheck.flatMap {
            case true  => Ok("ready")
            case false => ServiceUnavailable("database unavailable")
          }
      }

      // Metrics endpoint
      metricsRoutes = Http4sServerInterpreter[IO]().toRoutes(tapirMetrics.metricsEndpoint)
    } yield FlagEvalResources(flagRoutes, healthRoutes, tapirMetrics, serverOptions, metricsRoutes)
  }
}
