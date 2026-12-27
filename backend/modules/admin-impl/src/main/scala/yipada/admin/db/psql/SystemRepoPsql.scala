package yipada.admin.db.psql

import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.{
  DailyRequestRow,
  GrowthMetrics,
  OrgPlatformRow,
  OrgRequestRow,
  OrgStats,
  OrgTelemetryRow,
  OrgUsageRow,
  PaginatedResult,
  ProjectRequestRow,
  SdkDistributionRow,
  SdkInsights,
  SystemConnection,
  SystemOrganization,
  SystemRepo,
  SystemStats,
  SystemUser,
  UsageTrends,
}

class SystemRepoPsql extends SystemRepo[ConnectionIO] with DoobieOps {

  override def getStats: ConnectionIO[SystemStats] =
    sql"""
      SELECT
        (SELECT COUNT(*) FROM organizations)::INT,
        (SELECT COUNT(*) FROM projects)::INT,
        (SELECT COUNT(*) FROM feature_flags)::INT,
        (SELECT COUNT(*) FROM environments)::INT,
        (SELECT COUNT(*) FROM users)::INT,
        (SELECT COUNT(*) FROM sdk_sse_connections WHERE disconnected_at IS NULL)::INT
    """.query[SystemStats].unique

  override def getUsers(limit: Int, offset: Int): ConnectionIO[PaginatedResult[SystemUser]] =
    for {
      total <- sql"SELECT COUNT(*)::INT FROM users".query[Int].unique
      users <- sql"""
        SELECT
          u.id,
          u.email,
          u.first_name,
          u.last_name,
          u.auth_method,
          u.created_at,
          COUNT(DISTINCT g.organization_id)::INT as org_count,
          u.last_login_at
        FROM users u
        LEFT JOIN group_members gm ON gm.user_id = u.id
        LEFT JOIN groups g ON g.id = gm.group_id
        GROUP BY u.id, u.email, u.first_name, u.last_name, u.auth_method, u.created_at, u.last_login_at
        ORDER BY u.created_at DESC
        LIMIT $limit OFFSET $offset
      """.query[SystemUser].to[List]
    } yield PaginatedResult(users, total)

  override def getOrganizations(limit: Int, offset: Int): ConnectionIO[PaginatedResult[SystemOrganization]] =
    for {
      total <- sql"SELECT COUNT(*)::INT FROM organizations".query[Int].unique
      orgs  <- sql"""
        SELECT
          o.id,
          o.name,
          (SELECT COUNT(*) FROM projects p WHERE p.organization_id = o.id)::INT as project_count,
          (SELECT COUNT(DISTINCT gm.user_id) FROM groups g
           JOIN group_members gm ON gm.group_id = g.id
           WHERE g.organization_id = o.id)::INT as user_count,
          o.created_at
        FROM organizations o
        ORDER BY o.created_at DESC
        LIMIT $limit OFFSET $offset
      """.query[SystemOrganization].to[List]
    } yield PaginatedResult(orgs, total)

  override def getConnections(
      limit: Int,
      offset: Int,
      organizationId: Option[Int],
  ): ConnectionIO[PaginatedResult[SystemConnection]] = {
    val orgFilter = organizationId.fold(fr"")(id => fr"AND o.id = $id")

    val countQuery = fr"""
      SELECT COUNT(*)::INT
      FROM sdk_sse_connections c
      JOIN environments e ON e.id = c.environment_id
      JOIN projects p ON p.id = e.project_id
      JOIN organizations o ON o.id = p.organization_id
      WHERE c.disconnected_at IS NULL
    """ ++ orgFilter

    val selectQuery = fr"""
      SELECT
        c.id,
        o.id as org_id,
        o.name as org_name,
        p.id as project_id,
        p.name as project_name,
        e.id as env_id,
        e.name as env_name,
        c.sdk_name,
        c.sdk_version,
        c.connected_at,
        c.ip_address
      FROM sdk_sse_connections c
      JOIN environments e ON e.id = c.environment_id
      JOIN projects p ON p.id = e.project_id
      JOIN organizations o ON o.id = p.organization_id
      WHERE c.disconnected_at IS NULL
    """ ++ orgFilter ++ fr"""
      ORDER BY c.connected_at DESC
      LIMIT $limit OFFSET $offset
    """

    for {
      total       <- countQuery.query[Int].unique
      connections <- selectQuery.query[SystemConnection].to[List]
    } yield PaginatedResult(connections, total)
  }

  override def getOrganizationById(orgId: Int): ConnectionIO[Option[(Int, String)]] =
    sql"""
      SELECT id, name FROM organizations WHERE id = $orgId
    """.query[(Int, String)].option

  override def getOrgUsageHistory(orgId: Int): ConnectionIO[List[OrgUsageRow]] =
    sql"""
      WITH month_spine AS (
        SELECT generate_series(
          DATE_TRUNC('month', o.created_at),
          DATE_TRUNC('month', NOW()),
          INTERVAL '1 month'
        ) AS month_start
        FROM organizations o
        WHERE o.id = $orgId
      ),
      usage AS (
        SELECT
          DATE_TRUNC('month', bucket_start) AS month_start,
          SUM(request_count)::BIGINT          AS total_requests,
          SUM(single_flag_requests)::BIGINT   AS single_flag_requests,
          SUM(bulk_flag_requests)::BIGINT     AS bulk_flag_requests,
          SUM(completed_sse_sessions)::BIGINT AS completed_sse_sessions,
          SUM(sse_connection_seconds)::BIGINT AS sse_connection_seconds,
          SUM(sse_events_sent)::BIGINT        AS sse_events
        FROM sdk_usage_metrics
        WHERE organization_id = $orgId
        GROUP BY DATE_TRUNC('month', bucket_start)
      )
      SELECT
        TO_CHAR(m.month_start, 'YYYY-MM')             AS year_month,
        COALESCE(u.total_requests, 0)::BIGINT         AS total_requests,
        COALESCE(u.single_flag_requests, 0)::BIGINT   AS single_flag_requests,
        COALESCE(u.bulk_flag_requests, 0)::BIGINT     AS bulk_flag_requests,
        COALESCE(u.completed_sse_sessions, 0)::BIGINT AS completed_sse_sessions,
        COALESCE(u.sse_connection_seconds, 0)::BIGINT AS sse_connection_seconds,
        COALESCE(u.sse_events, 0)::BIGINT             AS sse_events
      FROM month_spine m
      LEFT JOIN usage u ON u.month_start = m.month_start
      ORDER BY year_month DESC
    """.query[OrgUsageRow].to[List]

  override def getOrgTelemetry(orgId: Int): ConnectionIO[List[OrgTelemetryRow]] =
    sql"""
      SELECT
        t.sdk_name,
        t.sdk_version,
        t.client_type,
        SUM(t.request_count)::BIGINT as request_count,
        MIN(t.first_seen_at) as first_seen_at,
        MAX(t.last_seen_at) as last_seen_at
      FROM sdk_telemetry t
      JOIN projects p ON p.id = t.project_id
      WHERE p.organization_id = $orgId
      GROUP BY t.sdk_name, t.sdk_version, t.client_type
      ORDER BY request_count DESC
    """.query[OrgTelemetryRow].to[List]

  override def getOrgPlatforms(orgId: Int): ConnectionIO[List[OrgPlatformRow]] =
    sql"""
      SELECT
        COALESCE(t.os, 'unknown') as os,
        COALESCE(t.arch, 'unknown') as arch,
        COUNT(*)::INT as count
      FROM sdk_telemetry t
      JOIN projects p ON p.id = t.project_id
      WHERE p.organization_id = $orgId
        AND (t.os IS NOT NULL OR t.arch IS NOT NULL)
      GROUP BY t.os, t.arch
      ORDER BY count DESC
    """.query[OrgPlatformRow].to[List]

  override def getActiveConnectionCountByOrg(orgId: Int): ConnectionIO[Int] =
    sql"""
      SELECT COUNT(*)::INT
      FROM sdk_sse_connections c
      JOIN environments e ON e.id = c.environment_id
      JOIN projects p ON p.id = e.project_id
      WHERE p.organization_id = $orgId
        AND c.disconnected_at IS NULL
    """.query[Int].unique

  // Dashboard methods

  override def getUsageTrends: ConnectionIO[UsageTrends] =
    sql"""
      SELECT
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('day', NOW()) THEN request_count END), 0)::BIGINT AS requests_today,
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('week', NOW()) THEN request_count END), 0)::BIGINT AS requests_this_week,
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('month', NOW()) THEN request_count END), 0)::BIGINT AS requests_this_month,
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('month', NOW() - INTERVAL '1 month')
                         AND bucket_start < DATE_TRUNC('month', NOW()) THEN request_count END), 0)::BIGINT AS requests_last_month
      FROM sdk_usage_metrics
      WHERE bucket_start >= DATE_TRUNC('month', NOW() - INTERVAL '1 month')
    """.query[UsageTrends].unique

  override def getDailyRequests(days: Int): ConnectionIO[List[DailyRequestRow]] =
    sql"""
      SELECT DATE(bucket_start)::TEXT AS date, COALESCE(SUM(request_count), 0)::BIGINT AS request_count
      FROM sdk_usage_metrics
      WHERE bucket_start >= NOW() - INTERVAL '1 day' * $days
      GROUP BY DATE(bucket_start)
      ORDER BY date ASC
    """.query[DailyRequestRow].to[List]

  override def getGrowthMetrics: ConnectionIO[GrowthMetrics] =
    sql"""
      SELECT
        (SELECT COUNT(*) FILTER (WHERE created_at >= DATE_TRUNC('month', NOW())) FROM organizations)::INT,
        (SELECT COUNT(*) FILTER (WHERE created_at >= DATE_TRUNC('month', NOW() - INTERVAL '1 month')
                                   AND created_at < DATE_TRUNC('month', NOW())) FROM organizations)::INT,
        (SELECT COUNT(*) FILTER (WHERE created_at >= DATE_TRUNC('month', NOW())) FROM users)::INT,
        (SELECT COUNT(*) FILTER (WHERE created_at >= DATE_TRUNC('month', NOW() - INTERVAL '1 month')
                                   AND created_at < DATE_TRUNC('month', NOW())) FROM users)::INT,
        (SELECT COUNT(*) FILTER (WHERE created_at >= DATE_TRUNC('month', NOW())) FROM feature_flags)::INT,
        (SELECT COUNT(*) FILTER (WHERE created_at >= DATE_TRUNC('month', NOW() - INTERVAL '1 month')
                                   AND created_at < DATE_TRUNC('month', NOW())) FROM feature_flags)::INT
    """.query[GrowthMetrics].unique

  override def getTopOrganizations(limit: Int): ConnectionIO[List[OrgRequestRow]] =
    sql"""
      SELECT o.id, o.name, COALESCE(SUM(m.request_count), 0)::BIGINT AS request_count
      FROM organizations o
      LEFT JOIN sdk_usage_metrics m ON m.organization_id = o.id
        AND m.bucket_start >= DATE_TRUNC('month', NOW())
      GROUP BY o.id, o.name
      ORDER BY request_count DESC
      LIMIT $limit
    """.query[OrgRequestRow].to[List]

  override def getTopProjects(limit: Int): ConnectionIO[List[ProjectRequestRow]] =
    sql"""
      SELECT p.id, p.name, o.name AS org_name, COALESCE(SUM(m.request_count), 0)::BIGINT AS request_count
      FROM projects p
      JOIN organizations o ON o.id = p.organization_id
      LEFT JOIN sdk_usage_metrics m ON m.project_id = p.id
        AND m.bucket_start >= DATE_TRUNC('month', NOW())
      GROUP BY p.id, p.name, o.name
      ORDER BY request_count DESC
      LIMIT $limit
    """.query[ProjectRequestRow].to[List]

  override def getSdkInsights: ConnectionIO[SdkInsights] =
    for {
      distribution <- sql"""
        WITH totals AS (
          SELECT sdk_name, SUM(request_count)::BIGINT AS cnt
          FROM sdk_telemetry
          GROUP BY sdk_name
        ),
        grand AS (
          SELECT COALESCE(NULLIF(SUM(cnt), 0), 1) AS total FROM totals
        )
        SELECT t.sdk_name, t.cnt, ROUND(t.cnt * 100.0 / g.total, 1)::DOUBLE PRECISION
        FROM totals t, grand g
        ORDER BY t.cnt DESC
      """.query[SdkDistributionRow].to[List]
      uniqueVersions <- sql"""
        SELECT COUNT(DISTINCT (sdk_name, sdk_version))::INT FROM sdk_telemetry
      """.query[Int].unique
    } yield SdkInsights(distribution, uniqueVersions)

  // Org-scoped analytics methods

  override def getOrgStats(orgId: Int): ConnectionIO[OrgStats] =
    sql"""
      SELECT
        (SELECT COUNT(*) FROM projects WHERE organization_id = $orgId)::INT,
        (SELECT COUNT(*) FROM feature_flags ff JOIN projects p ON p.id = ff.project_id WHERE p.organization_id = $orgId)::INT,
        (SELECT COUNT(*) FROM environments e JOIN projects p ON p.id = e.project_id WHERE p.organization_id = $orgId)::INT
    """.query[OrgStats].unique

  override def getOrgUsageTrends(orgId: Int): ConnectionIO[UsageTrends] =
    sql"""
      SELECT
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('day', NOW()) THEN request_count END), 0)::BIGINT AS requests_today,
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('week', NOW()) THEN request_count END), 0)::BIGINT AS requests_this_week,
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('month', NOW()) THEN request_count END), 0)::BIGINT AS requests_this_month,
        COALESCE(SUM(CASE WHEN bucket_start >= DATE_TRUNC('month', NOW() - INTERVAL '1 month')
                           AND bucket_start < DATE_TRUNC('month', NOW()) THEN request_count END), 0)::BIGINT AS requests_last_month
      FROM sdk_usage_metrics
      WHERE organization_id = $orgId
        AND bucket_start >= DATE_TRUNC('month', NOW() - INTERVAL '1 month')
    """.query[UsageTrends].unique

  override def getOrgDailyRequests(orgId: Int, days: Int): ConnectionIO[List[DailyRequestRow]] =
    sql"""
      SELECT DATE(bucket_start)::TEXT AS date, COALESCE(SUM(request_count), 0)::BIGINT AS request_count
      FROM sdk_usage_metrics
      WHERE organization_id = $orgId
        AND bucket_start >= NOW() - INTERVAL '1 day' * $days
      GROUP BY DATE(bucket_start)
      ORDER BY date ASC
    """.query[DailyRequestRow].to[List]
}
