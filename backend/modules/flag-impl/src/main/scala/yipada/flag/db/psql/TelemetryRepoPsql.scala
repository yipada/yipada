package yipada.flag.db.psql

import cats.syntax.functor.*
import io.circe.parser.*
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import yipada.db.DoobieOps
import yipada.flag.db.TelemetryRepo
import yipada.flag.model.{SdkTelemetry, SdkTelemetryRecord}

import java.time.Instant

class TelemetryRepoPsql extends TelemetryRepo[ConnectionIO] with DoobieOps {

  override def recordTelemetryCount(projectId: Int, telemetry: SdkTelemetry, count: Long): ConnectionIO[Unit] = {
    val featuresJson = telemetry.features.map(_.asJson.noSpaces)
    val clientType   = telemetry.clientType.value
    if count <= 0 then org.typelevel.doobie.free.connection.pure(())
    else
      sql"""
      INSERT INTO sdk_telemetry (
        project_id, sdk_name, sdk_version, client_type,
        runtime_version, os, arch, features,
        first_seen_at, last_seen_at, request_count
      )
      VALUES (
        $projectId, ${telemetry.sdkName}, ${telemetry.sdkVersion}, $clientType,
        ${telemetry.runtimeVersion}, ${telemetry.os}, ${telemetry.arch},
        $featuresJson::jsonb,
        now(), now(), $count
      )
      ON CONFLICT (project_id, sdk_name, sdk_version)
      DO UPDATE SET
        last_seen_at = now(),
        request_count = sdk_telemetry.request_count + $count,
        -- Update metadata to latest observed values
        client_type = EXCLUDED.client_type,
        runtime_version = COALESCE(EXCLUDED.runtime_version, sdk_telemetry.runtime_version),
        os = COALESCE(EXCLUDED.os, sdk_telemetry.os),
        arch = COALESCE(EXCLUDED.arch, sdk_telemetry.arch),
        features = COALESCE(EXCLUDED.features, sdk_telemetry.features)
    """.update.run.void
  }

  private case class TelemetryRow(
      projectId: Int,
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
      projectId = row.projectId,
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

  override def getByProject(projectId: Int): ConnectionIO[List[SdkTelemetryRecord]] =
    sql"""
      SELECT project_id, sdk_name, sdk_version, client_type, runtime_version, os, arch,
             features::text, first_seen_at, last_seen_at, request_count
      FROM sdk_telemetry
      WHERE project_id = $projectId
      ORDER BY request_count DESC, last_seen_at DESC
    """.query[TelemetryRow].to[List].map(_.map(rowToRecord))

  override def getSummaryByProject(projectId: Int): ConnectionIO[Map[String, Long]] =
    sql"""
      SELECT sdk_name, SUM(request_count) as total_requests
      FROM sdk_telemetry
      WHERE project_id = $projectId
      GROUP BY sdk_name
      ORDER BY total_requests DESC
    """.query[(String, Long)].to[List].map(_.toMap)
}
