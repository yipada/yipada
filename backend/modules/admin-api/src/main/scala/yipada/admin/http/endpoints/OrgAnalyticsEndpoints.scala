package yipada.admin.http.endpoints

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.core.model.OrgId

/** Organization analytics endpoints - org-scoped usage dashboard */
object OrgAnalyticsEndpoints {

  private val analyticsBase = orgBase
    .in("analytics")
    .tag("Organization Analytics")

  /** Org-level stats */
  case class OrgStatsResponse(
      totalProjects: Int,
      totalFlags: Int,
      totalEnvironments: Int,
      activeConnections: Int,
  )
  object OrgStatsResponse {
    given Codec[OrgStatsResponse] = deriveCodec
  }

  /** Composite response for the org analytics dashboard */
  case class OrgAnalyticsDashboardResponse(
      stats: OrgStatsResponse,
      usage: SystemEndpoints.UsageTrendsSection,
  )
  object OrgAnalyticsDashboardResponse {
    given Codec[OrgAnalyticsDashboardResponse] = deriveCodec
  }

  /** Get organization analytics dashboard */
  val getOrgAnalytics: Endpoint[String, OrgId, ErrorResponse, OrgAnalyticsDashboardResponse, Any] =
    analyticsBase.get
      .out(jsonBody[OrgAnalyticsDashboardResponse])
      .summary("Get organization analytics dashboard")
      .description(
        "Get aggregated analytics for an organization including usage trends. Requires org:analytics_read permission."
      )

  val all = List(getOrgAnalytics)
}
