package yipada.admin.http.endpoints

import io.circe.{Codec, Decoder, Encoder}
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.{AuditEntryId, OrgId, ProjectId}

import java.time.Instant
import scala.util.Try

/** User info for audit log entries */
case class AuditLogUser(
    firstName: String,
    lastName: String,
    email: String,
)

/** Audit log entry with user info for API response */
case class AuditLogEntry(
    id: AuditEntryId,
    timestamp: Instant,
    user: Option[AuditLogUser],
    action: AuditAction,
    entityType: EntityType,
    entityId: Int,
    beforeValue: Option[String],
    afterValue: Option[String],
)

/** Endpoint definitions for Audit Log (org-scoped) */
object AuditLogEndpoints {

  given auditActionCodec: Codec[AuditAction] = Codec.from(
    Decoder.decodeString.emap(str => Try(AuditAction.valueOf(str)).toEither.left.map(_ => s"Invalid action: $str")),
    Encoder.encodeString.contramap(_.toString),
  )

  given entityTypeCodec: Codec[EntityType] = Codec.from(
    Decoder.decodeString.emap(str => Try(EntityType.valueOf(str)).toEither.left.map(_ => s"Invalid entity type: $str")),
    Encoder.encodeString.contramap(_.toString),
  )

  given auditLogUserCodec: Codec[AuditLogUser]   = io.circe.generic.semiauto.deriveCodec
  given auditLogEntryCodec: Codec[AuditLogEntry] = io.circe.generic.semiauto.deriveCodec

  private val auditLogBase = orgBase.in("projects" / path[ProjectId]("projectId") / "audit-log").tag("Audit Log")

  /** List audit log. Input: (orgId, projectId, limit, offset) */
  val listAuditLog: Endpoint[String, (OrgId, ProjectId, Option[Int], Option[Int]), ErrorResponse, List[
    AuditLogEntry
  ], Any] =
    auditLogBase.get
      .in(query[Option[Int]]("limit").description("Maximum number of entries to return (default: 50)"))
      .in(query[Option[Int]]("offset").description("Number of entries to skip (default: 0)"))
      .out(jsonBody[List[AuditLogEntry]])
      .summary("List audit log")
      .description("List audit log entries for a project")

  val all = List(listAuditLog)
}
