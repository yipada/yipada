package yipada.flag

import cats.effect.{Concurrent, Ref}
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import yipada.flag.db.UsageMetricsRepo
import yipada.flag.http.endpoints.SseMetricsCallbacks
import yipada.flag.model.Environment
import yipada.metrics.Metrics

/**
 * Factory for creating usage metrics callbacks from a repository and transactor.
 *
 * Consolidates callback creation logic that was previously duplicated between
 * the Admin Server and API Server.
 */
object UsageMetricsCallbacks {

  /** Callback type for recording request metrics */
  type OnRequest[F[_]] = (Environment, Boolean) => F[Unit]

  /** SSE connection info for metrics on disconnect */
  private case class SseConnectionInfo(org: String, project: String, env: String)

  /** Create an onRequest callback for FlagService */
  def onRequest[F[_]](
      repo: UsageMetricsRepo[ConnectionIO],
      xa: ConnectionIO ~> F,
  ): OnRequest[F] = { (env: Environment, isBulk: Boolean) =>
    xa(repo.recordRequest(env.id, env.projectId, env.organizationId, isBulk))
  }

  /** Create SSE metrics callbacks for FlagEventsServerEndpoints */
  def sseCallbacks[F[_]: Concurrent](
      repo: UsageMetricsRepo[ConnectionIO],
      xa: ConnectionIO ~> F,
      metrics: Metrics[F],
  ): F[SseMetricsCallbacks[F]] =
    Ref.of[F, Map[Int, SseConnectionInfo]](Map.empty).map { connectionInfo =>
      SseMetricsCallbacks[F](
        onConnect = (env, apiKeyPrefix, sdkInfo, ipAddress) =>
          for {
            connId <- xa(repo.recordSseConnect(env.id, apiKeyPrefix, sdkInfo, ipAddress))
            info = SseConnectionInfo(env.organizationId.toString, env.projectName, env.name)
            _ <- connectionInfo.update(_ + (connId -> info))
            _ <- metrics.sseConnectionActive(info.org, info.project, info.env)
          } yield connId,
        onDisconnect = connectionId =>
          for {
            infoOpt <- connectionInfo.modify(m => (m - connectionId, m.get(connectionId)))
            _       <- infoOpt.traverse_(i => metrics.sseConnectionClosed(i.org, i.project, i.env))
            _       <- xa(repo.recordSseDisconnect(connectionId))
          } yield (),
        onEvent = env => xa(repo.recordSseEvent(env.id, env.projectId, env.organizationId)),
        onHeartbeat =
          (env, connectionId) => xa(repo.recordSseHeartbeat(connectionId, env.id, env.projectId, env.organizationId)),
      )
    }
}
