package yipada.flag.db

import yipada.flag.model.{MonthlyUsage, SdkTelemetry, SseConnection}

trait UsageMetricsRepo[F[_]] {

  /** Record a flag evaluation request (single or bulk) */
  def recordRequest(envId: Int, projectId: Int, orgId: Int, isBulk: Boolean): F[Unit]

  /** Record aggregated flag evaluation requests */
  def recordRequests(envId: Int, projectId: Int, orgId: Int, singleCount: Long, bulkCount: Long): F[Unit]

  /** Record SSE connection establishment, returns the connection ID */
  def recordSseConnect(envId: Int, apiKeyPrefix: String, sdkInfo: SdkTelemetry, ipAddress: Option[String]): F[Int]

  /** Record SSE disconnection (updates metrics with connection duration) */
  def recordSseDisconnect(connectionId: Int): F[Unit]

  /** Record SSE event sent (flag change notification) */
  def recordSseEvent(envId: Int, projectId: Int, orgId: Int): F[Unit]

  /** Record aggregated SSE events sent (flag change notifications) */
  def recordSseEvents(envId: Int, projectId: Int, orgId: Int, count: Long): F[Unit]

  /** Record SSE heartbeat sent - also accumulates connection seconds since last heartbeat */
  def recordSseHeartbeat(connectionId: Int, envId: Int, projectId: Int, orgId: Int): F[Unit]

  /** Record aggregated SSE heartbeats sent and accumulate connection seconds once since last flush */
  def recordSseHeartbeats(connectionId: Int, envId: Int, projectId: Int, orgId: Int, count: Long): F[Unit]

  /** Get monthly usage summary for an organization */
  def getMonthlyUsage(orgId: Int): F[Option[MonthlyUsage]]

  /** Get active SSE connections for an environment */
  def getActiveSseConnections(envId: Int): F[List[SseConnection]]

  /** Get active SSE connection count for an organization */
  def getActiveSseConnectionCount(orgId: Int): F[Int]

  /** Mark stale connections as disconnected and accumulate their remaining metrics */
  def closeStaleConnections(staleThresholdSeconds: Int): F[Int]
}
