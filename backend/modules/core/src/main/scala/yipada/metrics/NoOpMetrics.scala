package yipada.metrics

import cats.Applicative

class NoOpMetrics[F[_]: Applicative] extends Metrics[F] {
  private val unit = Applicative[F].pure(())

  override def flagEvaluationTotal(
      org: String,
      project: String,
      env: String,
      flagKey: String,
      result: String,
  ): F[Unit] = unit
  override def flagEvaluationDuration(
      org: String,
      project: String,
      env: String,
      flagKey: String,
      durationSeconds: Double,
  ): F[Unit]                                                                           = unit
  override def flagCacheHit: F[Unit]                                                   = unit
  override def flagCacheMiss: F[Unit]                                                  = unit
  override def sseConnectionActive(org: String, project: String, env: String): F[Unit] = unit
  override def sseConnectionClosed(org: String, project: String, env: String): F[Unit] = unit
}
