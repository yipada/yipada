package yipada.metrics

trait Metrics[F[_]] {
  def flagEvaluationTotal(org: String, project: String, env: String, flagKey: String, result: String): F[Unit]
  def flagEvaluationDuration(
      org: String,
      project: String,
      env: String,
      flagKey: String,
      durationSeconds: Double,
  ): F[Unit]
  def flagCacheHit: F[Unit]
  def flagCacheMiss: F[Unit]
  def sseConnectionActive(org: String, project: String, env: String): F[Unit]
  def sseConnectionClosed(org: String, project: String, env: String): F[Unit]
}
