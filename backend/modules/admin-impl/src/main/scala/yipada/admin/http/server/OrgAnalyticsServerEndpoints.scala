package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.SystemRepo
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.OrgAnalyticsEndpoints.*
import yipada.admin.http.endpoints.{OrgAnalyticsEndpoints, SystemEndpoints}
import yipada.core.model.OrgId

class OrgAnalyticsServerEndpoints[F[_]: Async](
    systemRepo: SystemRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  val getOrgAnalytics: ServerEndpoint[Any, F] =
    OrgAnalyticsEndpoints.getOrgAnalytics
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.AnalyticsRead) {
          val id = orgId.value
          for {
            stats       <- transact(systemRepo.getOrgStats(id))
            activeConns <- transact(systemRepo.getActiveConnectionCountByOrg(id))
            usage       <- transact(systemRepo.getOrgUsageTrends(id))
            daily       <- transact(systemRepo.getOrgDailyRequests(id, 7))
          } yield {
            // Calculate week-over-week change
            val prevWeekRequests   = usage.requestsLastMonth
            val weekOverWeekChange =
              if (prevWeekRequests > 0)
                Some(((usage.requestsThisWeek - prevWeekRequests).toDouble / prevWeekRequests) * 100)
              else None

            Right(
              OrgAnalyticsDashboardResponse(
                stats = OrgStatsResponse(
                  totalProjects = stats.totalProjects,
                  totalFlags = stats.totalFlags,
                  totalEnvironments = stats.totalEnvironments,
                  activeConnections = activeConns,
                ),
                usage = SystemEndpoints.UsageTrendsSection(
                  requestsToday = usage.requestsToday,
                  requestsThisWeek = usage.requestsThisWeek,
                  requestsThisMonth = usage.requestsThisMonth,
                  requestsLastMonth = usage.requestsLastMonth,
                  weekOverWeekChangePercent = weekOverWeekChange,
                  dailyRequests = daily.map(d => SystemEndpoints.DailyRequestCount(d.date, d.requestCount)),
                  peakConnectionsToday = activeConns,
                  peakConnectionsThisWeek = activeConns,
                ),
              )
            )
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(getOrgAnalytics)
}
