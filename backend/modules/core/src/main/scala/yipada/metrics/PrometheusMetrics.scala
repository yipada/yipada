package yipada.metrics

import cats.Applicative
import cats.syntax.applicative.*
import io.prometheus.metrics.core.metrics.{Counter, Gauge, Histogram}
import io.prometheus.metrics.model.registry.PrometheusRegistry

class PrometheusMetrics[F[_]: Applicative](registry: PrometheusRegistry) extends Metrics[F] {
  private val flagEvaluationsTotal: Counter = Counter
    .builder()
    .name("flag_evaluations_total")
    .help("Total number of flag evaluations")
    .labelNames("org", "project", "env", "flag", "result")
    .register(registry)

  private val flagCacheHitsTotal: Counter = Counter
    .builder()
    .name("flag_cache_hits_total")
    .help("Total number of flag cache hits")
    .register(registry)

  private val flagCacheMissesTotal: Counter = Counter
    .builder()
    .name("flag_cache_misses_total")
    .help("Total number of flag cache misses")
    .register(registry)

  private val flagEvaluationDurationHistogram: Histogram = Histogram
    .builder()
    .name("flag_evaluation_duration_seconds")
    .help("Duration of flag evaluations in seconds")
    .labelNames("org", "project", "env", "flag")
    .register(registry)

  private val sseConnectionsActive: Gauge = Gauge
    .builder()
    .name("sse_connections_active")
    .help("Number of active SSE connections")
    .labelNames("org", "project", "env")
    .register(registry)

  override def flagEvaluationTotal(
      org: String,
      project: String,
      env: String,
      flagKey: String,
      result: String,
  ): F[Unit] =
    flagEvaluationsTotal.labelValues(org, project, env, flagKey, result).inc().pure[F]

  override def flagEvaluationDuration(
      org: String,
      project: String,
      env: String,
      flagKey: String,
      durationSeconds: Double,
  ): F[Unit] =
    flagEvaluationDurationHistogram.labelValues(org, project, env, flagKey).observe(durationSeconds).pure[F]

  override def flagCacheHit: F[Unit] =
    flagCacheHitsTotal.inc().pure[F]

  override def flagCacheMiss: F[Unit] =
    flagCacheMissesTotal.inc().pure[F]

  override def sseConnectionActive(org: String, project: String, env: String): F[Unit] =
    sseConnectionsActive.labelValues(org, project, env).inc().pure[F]

  override def sseConnectionClosed(org: String, project: String, env: String): F[Unit] =
    sseConnectionsActive.labelValues(org, project, env).dec().pure[F]
}
