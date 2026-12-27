package yipada.admin.http.endpoints

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given

import java.time.Instant

/** System administration endpoints for cross-org visibility */
object SystemEndpoints {

  private val systemBase = endpoint
    .securityIn(auth.bearer[String]())
    .in("api" / "v1" / "system")
    .tag("System Administration")
    .errorOut(errorOutput)

  /** Pagination parameters */
  case class PaginationParams(limit: Int, offset: Int)

  private val paginationQuery: EndpointInput[PaginationParams] =
    query[Int]("limit").default(20).and(query[Int]("offset").default(0)).mapTo[PaginationParams]

  /** Connection filter parameters (pagination + optional org filter) */
  case class ConnectionsFilterParams(limit: Int, offset: Int, organizationId: Option[Int])

  private val connectionsFilterQuery: EndpointInput[ConnectionsFilterParams] =
    query[Int]("limit")
      .default(20)
      .and(query[Int]("offset").default(0))
      .and(query[Option[Int]]("organizationId"))
      .mapTo[ConnectionsFilterParams]

  /** Response types */
  case class SystemStatsResponse(
      totalOrganizations: Int,
      totalProjects: Int,
      totalFlags: Int,
      totalEnvironments: Int,
      totalUsers: Int,
      activeSseConnections: Int,
  )

  object SystemStatsResponse {
    given Codec[SystemStatsResponse] = deriveCodec
  }

  case class SystemUserResponse(
      id: Int,
      email: String,
      firstName: String,
      lastName: String,
      authMethod: String,
      createdAt: Instant,
      organizationCount: Int,
      lastActiveAt: Option[Instant],
  )

  object SystemUserResponse {
    given Codec[SystemUserResponse] = deriveCodec
  }

  case class PaginatedUsersResponse(
      items: List[SystemUserResponse],
      total: Int,
  )

  object PaginatedUsersResponse {
    given Codec[PaginatedUsersResponse] = deriveCodec
  }

  case class SystemOrganizationResponse(
      id: Int,
      name: String,
      projectCount: Int,
      userCount: Int,
      createdAt: Instant,
  )

  object SystemOrganizationResponse {
    given Codec[SystemOrganizationResponse] = deriveCodec
  }

  case class PaginatedOrganizationsResponse(
      items: List[SystemOrganizationResponse],
      total: Int,
  )

  object PaginatedOrganizationsResponse {
    given Codec[PaginatedOrganizationsResponse] = deriveCodec
  }

  case class SystemConnectionResponse(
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

  object SystemConnectionResponse {
    given Codec[SystemConnectionResponse] = deriveCodec
  }

  case class PaginatedConnectionsResponse(
      items: List[SystemConnectionResponse],
      total: Int,
  )

  object PaginatedConnectionsResponse {
    given Codec[PaginatedConnectionsResponse] = deriveCodec
  }

  /** Monthly usage breakdown for an organization */
  case class MonthlyUsageDetail(
      yearMonth: String,
      totalRequests: Long,
      singleFlagRequests: Long,
      bulkFlagRequests: Long,
      completedSseSessions: Long,
      sseConnectionHours: BigDecimal,
      sseEvents: Long,
  )

  object MonthlyUsageDetail {
    given Codec[MonthlyUsageDetail] = deriveCodec
  }

  /** Organization usage response with current and historical data */
  case class OrgUsageResponse(
      organizationId: Int,
      organizationName: String,
      currentMonth: MonthlyUsageDetail,
      previousMonths: List[MonthlyUsageDetail],
      activeConnections: Int,
  )

  object OrgUsageResponse {
    given Codec[OrgUsageResponse] = deriveCodec
  }

  /** SDK summary for telemetry */
  case class SdkSummary(
      sdkName: String,
      sdkVersion: String,
      clientType: String,
      requestCount: Long,
      firstSeenAt: Instant,
      lastSeenAt: Instant,
  )

  object SdkSummary {
    given Codec[SdkSummary] = deriveCodec
  }

  /** Platform summary for telemetry */
  case class PlatformSummary(
      os: String,
      arch: String,
      count: Int,
  )

  object PlatformSummary {
    given Codec[PlatformSummary] = deriveCodec
  }

  /** Organization telemetry response */
  case class OrgTelemetryResponse(
      organizationId: Int,
      organizationName: String,
      sdks: List[SdkSummary],
      platforms: List[PlatformSummary],
      totalRequestCount: Long,
  )

  object OrgTelemetryResponse {
    given Codec[OrgTelemetryResponse] = deriveCodec
  }

  /** Get system-wide statistics */
  val getStats: Endpoint[String, Unit, ErrorResponse, SystemStatsResponse, Any] =
    systemBase.get
      .in("stats")
      .out(jsonBody[SystemStatsResponse])
      .summary("Get system statistics")
      .description("Get aggregated statistics across all organizations. Requires system admin role.")

  /** List all users with org counts */
  val getUsers: Endpoint[String, PaginationParams, ErrorResponse, PaginatedUsersResponse, Any] =
    systemBase.get
      .in("users")
      .in(paginationQuery)
      .out(jsonBody[PaginatedUsersResponse])
      .summary("List all users")
      .description("Get all users with their organization counts. Requires system admin role.")

  /** List all organizations with stats */
  val getOrganizations: Endpoint[String, PaginationParams, ErrorResponse, PaginatedOrganizationsResponse, Any] =
    systemBase.get
      .in("organizations")
      .in(paginationQuery)
      .out(jsonBody[PaginatedOrganizationsResponse])
      .summary("List all organizations")
      .description("Get all organizations with project and user counts. Requires system admin role.")

  /** List active SSE connections */
  val getConnections: Endpoint[String, ConnectionsFilterParams, ErrorResponse, PaginatedConnectionsResponse, Any] =
    systemBase.get
      .in("connections")
      .in(connectionsFilterQuery)
      .out(jsonBody[PaginatedConnectionsResponse])
      .summary("List active SSE connections")
      .description("Get all active SDK SSE connections. Optionally filter by organization. Requires system admin role.")

  /** Get organization usage statistics */
  val getOrgUsage: Endpoint[String, Int, ErrorResponse, OrgUsageResponse, Any] =
    systemBase.get
      .in("organizations" / path[Int]("orgId") / "usage")
      .out(jsonBody[OrgUsageResponse])
      .summary("Get organization usage")
      .description("Get usage statistics for a specific organization. Requires system admin role.")

  /** Get organization SDK telemetry */
  val getOrgTelemetry: Endpoint[String, Int, ErrorResponse, OrgTelemetryResponse, Any] =
    systemBase.get
      .in("organizations" / path[Int]("orgId") / "telemetry")
      .out(jsonBody[OrgTelemetryResponse])
      .summary("Get organization telemetry")
      .description("Get SDK telemetry data for a specific organization. Requires system admin role.")

  // Dashboard types
  case class DailyRequestCount(date: String, requestCount: Long)
  object DailyRequestCount {
    given Codec[DailyRequestCount] = deriveCodec
  }

  case class UsageTrendsSection(
      requestsToday: Long,
      requestsThisWeek: Long,
      requestsThisMonth: Long,
      requestsLastMonth: Long,
      weekOverWeekChangePercent: Option[Double],
      dailyRequests: List[DailyRequestCount],
      peakConnectionsToday: Int,
      peakConnectionsThisWeek: Int,
  )
  object UsageTrendsSection {
    given Codec[UsageTrendsSection] = deriveCodec
  }

  case class GrowthMetricsSection(
      newOrgsThisMonth: Int,
      newOrgsLastMonth: Int,
      newUsersThisMonth: Int,
      newUsersLastMonth: Int,
      newFlagsThisMonth: Int,
      newFlagsLastMonth: Int,
  )
  object GrowthMetricsSection {
    given Codec[GrowthMetricsSection] = deriveCodec
  }

  case class OrgRequestCount(organizationId: Int, organizationName: String, requestCount: Long)
  object OrgRequestCount {
    given Codec[OrgRequestCount] = deriveCodec
  }

  case class ProjectRequestCount(
      projectId: Int,
      projectName: String,
      organizationName: String,
      requestCount: Long,
  )
  object ProjectRequestCount {
    given Codec[ProjectRequestCount] = deriveCodec
  }

  case class TopListsSection(
      topOrgsByRequests: List[OrgRequestCount],
      topProjectsByRequests: List[ProjectRequestCount],
  )
  object TopListsSection {
    given Codec[TopListsSection] = deriveCodec
  }

  case class SdkDistributionEntry(sdkName: String, requestCount: Long, percentage: Double)
  object SdkDistributionEntry {
    given Codec[SdkDistributionEntry] = deriveCodec
  }

  case class SdkInsightsSection(
      sdkDistribution: List[SdkDistributionEntry],
      uniqueSdkVersionCount: Int,
  )
  object SdkInsightsSection {
    given Codec[SdkInsightsSection] = deriveCodec
  }

  case class SystemDashboardResponse(
      stats: SystemStatsResponse,
      usage: UsageTrendsSection,
      growth: GrowthMetricsSection,
      topLists: TopListsSection,
      sdkInsights: SdkInsightsSection,
  )
  object SystemDashboardResponse {
    given Codec[SystemDashboardResponse] = deriveCodec
  }

  /** Get system dashboard with all metrics */
  val getDashboard: Endpoint[String, Unit, ErrorResponse, SystemDashboardResponse, Any] =
    systemBase.get
      .in("dashboard")
      .out(jsonBody[SystemDashboardResponse])
      .summary("Get system dashboard")
      .description(
        "Get aggregated dashboard metrics including usage trends, growth, top lists, and SDK insights. Requires system admin role."
      )

  /** Preview the impact of deleting a user (same shape as the self-delete preview). */
  val deletionPreview: Endpoint[String, Int, ErrorResponse, DeletionPreviewResponse, Any] =
    systemBase.get
      .in("users" / path[Int]("userId") / "deletion-preview")
      .out(jsonBody[DeletionPreviewResponse])
      .summary("Preview user deletion")
      .description(
        "Show which orgs would be cascaded and which orgs need a new admin. Requires system admin role."
      )

  /** Hard-delete a user (same effect as user self-deletion). */
  val deleteUser: Endpoint[String, Int, ErrorResponse, Unit, Any] =
    systemBase.delete
      .in("users" / path[Int]("userId"))
      .out(emptyOutput)
      .summary("Delete a user")
      .description(
        "Hard-delete a user account. Same flow as user self-deletion: cascades sole-member orgs, " +
          "revokes refresh tokens. Requires system admin role."
      )

  /** A link the admin passes on to a user who forgot their password. */
  case class PasswordResetLinkResponse(resetUrl: String, expiresAt: Instant)
  object PasswordResetLinkResponse {
    given Codec[PasswordResetLinkResponse] = deriveCodec
  }

  val createPasswordResetLink: Endpoint[String, Int, ErrorResponse, PasswordResetLinkResponse, Any] =
    systemBase.post
      .in("users" / path[Int]("userId") / "password-reset-link")
      .out(jsonBody[PasswordResetLinkResponse])
      .summary("Create a password reset link")
      .description(
        "Create a single-use link to set a new password, for servers that cannot send emails. " +
          "Replaces any earlier unused link for the user. Requires system admin role."
      )

  val all = List(
    getStats,
    getUsers,
    getOrganizations,
    getConnections,
    getOrgUsage,
    getOrgTelemetry,
    getDashboard,
    deletionPreview,
    deleteUser,
    createPasswordResetLink,
  )
}
