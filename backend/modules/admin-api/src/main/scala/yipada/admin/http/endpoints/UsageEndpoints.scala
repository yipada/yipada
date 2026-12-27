package yipada.admin.http.endpoints

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{OrgId, ProjectId}

import java.time.Instant

/** Usage metrics API endpoint definitions */
object UsageEndpoints {

  // =============================================================================
  // Response Models
  // =============================================================================

  /** Monthly usage summary for an organization */
  case class MonthlyUsageResponse(
      yearMonth: String,
      totalRequests: Long,
      totalCompletedSseSessions: Long,
      totalSseConnectionHours: BigDecimal,
      totalSseEvents: Long,
  )

  object MonthlyUsageResponse {
    given Codec[MonthlyUsageResponse] = deriveCodec
  }

  /** Active SSE connection */
  case class SseConnectionResponse(
      id: Int,
      environmentId: Int,
      apiKeyPrefix: String,
      sdkName: Option[String],
      sdkVersion: Option[String],
      connectedAt: Instant,
      ipAddress: Option[String],
  )

  object SseConnectionResponse {
    given Codec[SseConnectionResponse] = deriveCodec
  }

  /** Full organization usage response */
  case class OrganizationUsageResponse(
      monthlyUsage: Option[MonthlyUsageResponse],
      activeSseConnections: Int,
  )

  object OrganizationUsageResponse {
    given Codec[OrganizationUsageResponse] = deriveCodec
  }

  /** Environment usage details */
  case class EnvironmentUsageResponse(
      environmentId: Int,
      environmentName: String,
      activeSseConnections: List[SseConnectionResponse],
  )

  object EnvironmentUsageResponse {
    given Codec[EnvironmentUsageResponse] = deriveCodec
  }

  // =============================================================================
  // Endpoints
  // =============================================================================

  private val usageBase = orgBase.in("usage").tag("Usage")

  /** Get organization usage summary. Input: orgId */
  val getOrganizationUsage: Endpoint[String, OrgId, ErrorResponse, OrganizationUsageResponse, Any] =
    usageBase.get
      .out(jsonBody[OrganizationUsageResponse])
      .summary("Get organization usage")
      .description("Get usage summary and active connections for an organization")

  /** Get active SSE connections for a project. Input: (orgId, projectId) */
  val getProjectConnections: Endpoint[String, (OrgId, ProjectId), ErrorResponse, List[EnvironmentUsageResponse], Any] =
    orgBase
      .in("projects")
      .in(path[ProjectId]("projectId"))
      .in("usage")
      .in("connections")
      .tag("Usage")
      .get
      .out(jsonBody[List[EnvironmentUsageResponse]])
      .summary("Get project SSE connections")
      .description("Get active SSE connections grouped by environment for a project")

  val all = List(
    getOrganizationUsage,
    getProjectConnections,
  )
}
