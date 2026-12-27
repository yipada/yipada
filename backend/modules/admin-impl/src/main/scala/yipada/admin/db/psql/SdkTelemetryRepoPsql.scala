package yipada.admin.db.psql

import io.circe.parser.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import yipada.admin.db.{SdkTelemetryRecord, SdkTelemetryRepo}
import yipada.core.model.ProjectId

import java.time.Instant

class SdkTelemetryRepoPsql extends SdkTelemetryRepo[ConnectionIO] with DoobieOps {

  private case class TelemetryRow(
      sdkName: String,
      sdkVersion: String,
      clientType: String,
      runtimeVersion: Option[String],
      os: Option[String],
      arch: Option[String],
      features: Option[String],
      firstSeenAt: Instant,
      lastSeenAt: Instant,
      requestCount: Long,
  )

  private def rowToRecord(row: TelemetryRow): SdkTelemetryRecord = {
    val featuresMap = row.features.flatMap { json =>
      parse(json).toOption.flatMap(_.as[Map[String, String]].toOption)
    }
    SdkTelemetryRecord(
      sdkName = row.sdkName,
      sdkVersion = row.sdkVersion,
      clientType = row.clientType,
      runtimeVersion = row.runtimeVersion,
      os = row.os,
      arch = row.arch,
      features = featuresMap,
      firstSeenAt = row.firstSeenAt,
      lastSeenAt = row.lastSeenAt,
      requestCount = row.requestCount,
    )
  }

  override def getByProject(projectId: ProjectId): ConnectionIO[List[SdkTelemetryRecord]] =
    sql"""
      SELECT sdk_name, sdk_version, client_type, runtime_version, os, arch,
             features::text, first_seen_at, last_seen_at, request_count
      FROM sdk_telemetry
      WHERE project_id = $projectId
      ORDER BY request_count DESC, last_seen_at DESC
    """.query[TelemetryRow].to[List].map(_.map(rowToRecord))

  override def getSummaryByProject(projectId: ProjectId): ConnectionIO[Map[String, Long]] =
    sql"""
      SELECT sdk_name, SUM(request_count) as total_requests
      FROM sdk_telemetry
      WHERE project_id = $projectId
      GROUP BY sdk_name
      ORDER BY total_requests DESC
    """.query[(String, Long)].to[List].map(_.toMap)
}

object SdkTelemetryRepoPsql {
  def apply(): SdkTelemetryRepoPsql = new SdkTelemetryRepoPsql()
}
