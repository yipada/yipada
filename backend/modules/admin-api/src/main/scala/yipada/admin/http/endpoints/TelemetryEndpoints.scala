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

/** SDK Telemetry response models */
object TelemetryEndpoints {

  /** Individual telemetry record */
  case class TelemetryRecord(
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

  object TelemetryRecord {
    given Codec[TelemetryRecord] = deriveCodec
  }

  /** Summary of SDK usage by name */
  case class TelemetrySummary(
      sdkName: String,
      totalRequests: Long,
  )

  object TelemetrySummary {
    given Codec[TelemetrySummary] = deriveCodec
  }

  /** Full telemetry response for a project */
  case class ProjectTelemetry(
      records: List[TelemetryRecord],
      summary: List[TelemetrySummary],
  )

  object ProjectTelemetry {
    given Codec[ProjectTelemetry] = deriveCodec
  }

  private val telemetryBase = orgBase.in("projects").in(path[ProjectId]("projectId")).in("telemetry").tag("Telemetry")

  /** Get telemetry for a project. Input: (orgId, projectId) */
  val getProjectTelemetry: Endpoint[String, (OrgId, ProjectId), ErrorResponse, ProjectTelemetry, Any] =
    telemetryBase.get
      .out(jsonBody[ProjectTelemetry])
      .summary("Get project telemetry")
      .description("Get SDK usage telemetry for a project")

  val all = List(getProjectTelemetry)
}
