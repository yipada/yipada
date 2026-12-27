package yipada.admin.db

import yipada.core.model.ProjectId

import java.time.Instant

/** SDK telemetry record for admin API responses */
case class SdkTelemetryRecord(
    sdkName: String,
    sdkVersion: String,
    clientType: String,
    runtimeVersion: Option[String],
    os: Option[String],
    arch: Option[String],
    features: Option[Map[String, String]],
    firstSeenAt: Instant,
    lastSeenAt: Instant,
    requestCount: Long,
)

trait SdkTelemetryRepo[F[_]] {

  /** Get all telemetry records for a project */
  def getByProject(projectId: ProjectId): F[List[SdkTelemetryRecord]]

  /** Get telemetry summary for a project (SDK names and their request counts) */
  def getSummaryByProject(projectId: ProjectId): F[Map[String, Long]]
}
