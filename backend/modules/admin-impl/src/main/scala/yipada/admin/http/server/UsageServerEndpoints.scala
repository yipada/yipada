package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.{EnvironmentRepo, MonthlyUsageRecord, SseConnectionRecord, UsageMetricsRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.UsageEndpoints
import yipada.admin.http.endpoints.UsageEndpoints.*

class UsageServerEndpoints[F[_]: Async](
    usageMetricsRepo: UsageMetricsRepo[ConnectionIO],
    environmentRepo: EnvironmentRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  private def monthlyUsageToResponse(usage: MonthlyUsageRecord): MonthlyUsageResponse =
    MonthlyUsageResponse(
      yearMonth = usage.yearMonth,
      totalRequests = usage.totalRequests,
      totalCompletedSseSessions = usage.totalCompletedSseSessions,
      totalSseConnectionHours = usage.totalSseConnectionHours,
      totalSseEvents = usage.totalSseEvents,
    )

  private def sseConnectionToResponse(conn: SseConnectionRecord): SseConnectionResponse =
    SseConnectionResponse(
      id = conn.id,
      environmentId = conn.environmentId,
      apiKeyPrefix = conn.apiKeyPrefix,
      sdkName = conn.sdkName,
      sdkVersion = conn.sdkVersion,
      connectedAt = conn.connectedAt,
      ipAddress = conn.ipAddress,
    )

  val getOrganizationUsage: ServerEndpoint[Any, F] =
    UsageEndpoints.getOrganizationUsage
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.Read) {
          for {
            monthlyUsage      <- transact(usageMetricsRepo.getMonthlyUsage(orgId))
            activeConnections <- transact(usageMetricsRepo.getActiveSseConnectionCount(orgId))
          } yield Right(
            OrganizationUsageResponse(
              monthlyUsage = monthlyUsage.map(monthlyUsageToResponse),
              activeSseConnections = activeConnections,
            )
          )
        }
      }

  val getProjectConnections: ServerEndpoint[Any, F] =
    UsageEndpoints.getProjectConnections
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Read) {
          for {
            environments <- transact(environmentRepo.listByProjectId(orgId, projectId))
            envUsages    <- environments.traverse { env =>
              transact(usageMetricsRepo.getActiveSseConnections(env.id)).map { connections =>
                EnvironmentUsageResponse(
                  environmentId = env.id.value,
                  environmentName = env.data.name,
                  activeSseConnections = connections.map(sseConnectionToResponse),
                )
              }
            }
          } yield Right(envUsages)
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    getOrganizationUsage,
    getProjectConnections,
  )
}
