package yipada.admin.db

import java.time.Instant

/** System statistics for admin dashboard */
case class SystemStats(
    totalOrganizations: Int,
    totalProjects: Int,
    totalFlags: Int,
    totalEnvironments: Int,
    totalUsers: Int,
    activeSseConnections: Int,
)

/** User with organization count */
case class SystemUser(
    id: Int,
    email: String,
    firstName: String,
    lastName: String,
    authMethod: String,
    createdAt: Instant,
    organizationCount: Int,
    lastActiveAt: Option[Instant],
)

/** Organization with project and user counts */
case class SystemOrganization(
    id: Int,
    name: String,
    projectCount: Int,
    userCount: Int,
    createdAt: Instant,
)

/** Active SSE connection with context */
case class SystemConnection(
    id: Int,
    organizationId: Int,
    organizationName: String,
    projectId: Int,
    projectName: String,
    environmentId: Int,
    environmentName: String,
    sdkName: Option[String],
    sdkVersion: Option[String],
    connectedAt: Instant,
    ipAddress: Option[String],
)

/** Paginated result with total count */
case class PaginatedResult[A](items: List[A], total: Int)

/** Monthly usage data for an organization */
case class OrgUsageRow(
    yearMonth: String,
    totalRequests: Long,
    singleFlagRequests: Long,
    bulkFlagRequests: Long,
    completedSseSessions: Long,
    sseConnectionSeconds: Long,
    sseEvents: Long,
)

/** SDK telemetry data for an organization */
case class OrgTelemetryRow(
    sdkName: String,
    sdkVersion: String,
    clientType: String,
    requestCount: Long,
    firstSeenAt: Instant,
    lastSeenAt: Instant,
)

/** Platform summary data */
case class OrgPlatformRow(
    os: String,
    arch: String,
    count: Int,
)

/** Usage trends for dashboard */
case class UsageTrends(
    requestsToday: Long,
    requestsThisWeek: Long,
    requestsThisMonth: Long,
    requestsLastMonth: Long,
)

/** Daily request count for sparkline */
case class DailyRequestRow(date: String, requestCount: Long)

/** Growth metrics for dashboard */
case class GrowthMetrics(
    newOrgsThisMonth: Int,
    newOrgsLastMonth: Int,
    newUsersThisMonth: Int,
    newUsersLastMonth: Int,
    newFlagsThisMonth: Int,
    newFlagsLastMonth: Int,
)

/** Organization request count for top list */
case class OrgRequestRow(organizationId: Int, organizationName: String, requestCount: Long)

/** Project request count for top list */
case class ProjectRequestRow(
    projectId: Int,
    projectName: String,
    organizationName: String,
    requestCount: Long,
)

/** SDK distribution entry */
case class SdkDistributionRow(sdkName: String, requestCount: Long, percentage: Double)

/** SDK insights for dashboard */
case class SdkInsights(
    distribution: List[SdkDistributionRow],
    uniqueVersionCount: Int,
)

/** Organization stats for org analytics dashboard */
case class OrgStats(totalProjects: Int, totalFlags: Int, totalEnvironments: Int)

trait SystemRepo[F[_]] {
  def getStats: F[SystemStats]
  def getUsers(limit: Int, offset: Int): F[PaginatedResult[SystemUser]]
  def getOrganizations(limit: Int, offset: Int): F[PaginatedResult[SystemOrganization]]
  def getConnections(limit: Int, offset: Int, organizationId: Option[Int]): F[PaginatedResult[SystemConnection]]
  def getOrganizationById(orgId: Int): F[Option[(Int, String)]]
  def getOrgUsageHistory(orgId: Int): F[List[OrgUsageRow]]
  def getOrgTelemetry(orgId: Int): F[List[OrgTelemetryRow]]
  def getOrgPlatforms(orgId: Int): F[List[OrgPlatformRow]]
  def getActiveConnectionCountByOrg(orgId: Int): F[Int]

  // Dashboard methods
  def getUsageTrends: F[UsageTrends]
  def getDailyRequests(days: Int): F[List[DailyRequestRow]]
  def getGrowthMetrics: F[GrowthMetrics]
  def getTopOrganizations(limit: Int): F[List[OrgRequestRow]]
  def getTopProjects(limit: Int): F[List[ProjectRequestRow]]
  def getSdkInsights: F[SdkInsights]

  // Org-scoped analytics methods
  def getOrgStats(orgId: Int): F[OrgStats]
  def getOrgUsageTrends(orgId: Int): F[UsageTrends]
  def getOrgDailyRequests(orgId: Int, days: Int): F[List[DailyRequestRow]]
}
