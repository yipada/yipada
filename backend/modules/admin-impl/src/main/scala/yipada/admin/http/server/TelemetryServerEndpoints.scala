package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.{SdkTelemetryRecord, SdkTelemetryRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.TelemetryEndpoints
import yipada.admin.http.endpoints.TelemetryEndpoints.{ProjectTelemetry, TelemetryRecord, TelemetrySummary}

class TelemetryServerEndpoints[F[_]: Async](
    repo: SdkTelemetryRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  private def toApiRecord(r: SdkTelemetryRecord): TelemetryRecord =
    TelemetryRecord(
      sdkName = r.sdkName,
      sdkVersion = r.sdkVersion,
      clientType = r.clientType,
      runtimeVersion = r.runtimeVersion,
      os = r.os,
      arch = r.arch,
      features = r.features,
      firstSeenAt = r.firstSeenAt,
      lastSeenAt = r.lastSeenAt,
      requestCount = r.requestCount,
    )

  val getProjectTelemetry: ServerEndpoint[Any, F] =
    TelemetryEndpoints.getProjectTelemetry
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          for {
            records <- transact(repo.getByProject(projectId))
            summary <- transact(repo.getSummaryByProject(projectId))
          } yield Right(
            ProjectTelemetry(
              records = records.map(toApiRecord),
              summary = summary.toList.map { case (name, count) => TelemetrySummary(name, count) },
            )
          )
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(getProjectTelemetry)
}
