package yipada.admin.http.endpoints

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.admin.model.FlagRulesVersion
import yipada.core.model.{EnvId, FeatureFlagId, OrgId, ProjectId}

/** Endpoint definitions for Flag Rules Version management */
object FlagVersionEndpoints {

  case class PaginatedVersionsResponse(items: List[FlagRulesVersion], total: Int)

  object PaginatedVersionsResponse {
    given Codec[PaginatedVersionsResponse] = deriveCodec
  }

  given Schema[PaginatedVersionsResponse] =
    Schema.derived[PaginatedVersionsResponse]

  private val versionsBase = orgBase
    .in(
      "projects" / path[ProjectId]("projectId") / "flags" / path[FeatureFlagId]("flagId") / "environments" / path[
        EnvId
      ]("envId") / "rules" / "versions"
    )
    .tag("Flag Versions")

  /** List rule versions. Input: (orgId, projectId, flagId, envId, limit, offset) */
  val listVersions: Endpoint[
    String,
    (OrgId, ProjectId, FeatureFlagId, EnvId, Option[Int], Option[Int]),
    ErrorResponse,
    PaginatedVersionsResponse,
    Any,
  ] =
    versionsBase.get
      .in(query[Option[Int]]("limit"))
      .in(query[Option[Int]]("offset"))
      .out(jsonBody[PaginatedVersionsResponse])
      .summary("List flag rule versions")
      .description("List version history for flag rules in a specific environment")

  /** Rollback rules to a version. Input: (orgId, projectId, flagId, envId, version) */
  val rollbackToVersion: Endpoint[
    String,
    (OrgId, ProjectId, FeatureFlagId, EnvId, Int),
    ErrorResponse,
    Unit,
    Any,
  ] =
    versionsBase.post
      .in(path[Int]("version") / "rollback")
      .out(statusCode(StatusCode.NoContent))
      .summary("Rollback flag rules to version")
      .description("Restore flag rules to a previous version (creates a new version)")

  val all = List(listVersions, rollbackToVersion)
}
