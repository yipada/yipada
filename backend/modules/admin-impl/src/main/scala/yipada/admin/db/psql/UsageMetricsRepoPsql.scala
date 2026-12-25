package yipada.admin.db.psql

import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import yipada.admin.db.{MonthlyUsageRecord, SseConnectionRecord, UsageMetricsRepo}
import yipada.core.model.{EnvId, OrgId}

import java.time.{YearMonth, ZoneOffset}

class UsageMetricsRepoPsql extends UsageMetricsRepo[ConnectionIO] with DoobieOps {

  override def getMonthlyUsage(orgId: OrgId): ConnectionIO[Option[MonthlyUsageRecord]] = {
    val yearMonth    = YearMonth.now(ZoneOffset.UTC)
    val startOfMonth = yearMonth.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant
    val endOfMonth   = yearMonth.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant

    sql"""
      SELECT
        $orgId,
        ${yearMonth.toString},
        COALESCE(SUM(request_count), 0),
        COALESCE(SUM(completed_sse_sessions), 0),
        COALESCE(SUM(sse_connection_seconds) / 3600.0, 0),
        COALESCE(SUM(sse_events_sent), 0)
      FROM sdk_usage_metrics
      WHERE organization_id = $orgId
        AND bucket_start >= $startOfMonth
        AND bucket_start < $endOfMonth
    """.query[MonthlyUsageRecord].option
  }

  override def getActiveSseConnections(envId: EnvId): ConnectionIO[List[SseConnectionRecord]] =
    sql"""
      SELECT id, environment_id, api_key_prefix, sdk_name, sdk_version, connected_at, ip_address
      FROM sdk_sse_connections
      WHERE environment_id = $envId AND disconnected_at IS NULL
      ORDER BY connected_at DESC
    """.query[SseConnectionRecord].to[List]

  override def getActiveSseConnectionCount(orgId: OrgId): ConnectionIO[Int] =
    sql"""
      SELECT COUNT(*)::int
      FROM sdk_sse_connections c
      JOIN environments e ON e.id = c.environment_id
      JOIN projects p ON p.id = e.project_id
      WHERE p.organization_id = $orgId AND c.disconnected_at IS NULL
    """.query[Int].unique
}

object UsageMetricsRepoPsql {
  def apply(): UsageMetricsRepoPsql = new UsageMetricsRepoPsql()
}
