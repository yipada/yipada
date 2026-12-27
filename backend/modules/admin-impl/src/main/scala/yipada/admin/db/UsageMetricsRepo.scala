package yipada.admin.db

import yipada.core.model.{EnvId, OrgId}

import java.time.Instant

/** Active SSE connection record */
case class SseConnectionRecord(
    id: Int,
    environmentId: Int,
    apiKeyPrefix: String,
    sdkName: Option[String],
    sdkVersion: Option[String],
    connectedAt: Instant,
    ipAddress: Option[String],
)

/** Monthly usage summary record */
case class MonthlyUsageRecord(
    orgId: Int,
    yearMonth: String,
    totalRequests: Long,
    totalCompletedSseSessions: Long,
    totalSseConnectionHours: BigDecimal,
    totalSseEvents: Long,
)

/** Repository for reading usage metrics (admin API) */
trait UsageMetricsRepo[F[_]] {

  /** Get monthly usage summary for an organization */
  def getMonthlyUsage(orgId: OrgId): F[Option[MonthlyUsageRecord]]

  /** Get active SSE connections for an environment */
  def getActiveSseConnections(envId: EnvId): F[List[SseConnectionRecord]]

  /** Get active SSE connection count for an organization */
  def getActiveSseConnectionCount(orgId: OrgId): F[Int]
}
