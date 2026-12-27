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
import yipada.admin.model.DeletedFeatureFlag
import yipada.core.model.{FeatureFlag, FeatureFlagData, FeatureFlagId, OrgId, ProjectId}

/** Endpoint definitions for Feature Flag management (org-scoped) */
object FeatureFlagEndpoints {

  case class PaginatedFlagsResponse(items: List[FeatureFlag], total: Int)

  object PaginatedFlagsResponse {
    given Codec[PaginatedFlagsResponse] = deriveCodec
  }

  case class PaginatedDeletedFlagsResponse(items: List[DeletedFeatureFlag], total: Int)

  object PaginatedDeletedFlagsResponse {
    given Codec[PaginatedDeletedFlagsResponse] = deriveCodec
  }

  private val flagsBase = orgBase.in("projects" / path[ProjectId]("projectId") / "flags").tag("Feature Flags")

  /** List flags in a project. Input: (orgId, projectId, search, limit, offset) */
  val listFlags: Endpoint[
    String,
    (OrgId, ProjectId, Option[String], Option[Int], Option[Int]),
    ErrorResponse,
    PaginatedFlagsResponse,
    Any,
  ] =
    flagsBase.get
      .in(query[Option[String]]("search"))
      .in(query[Option[Int]]("limit"))
      .in(query[Option[Int]]("offset"))
      .out(jsonBody[PaginatedFlagsResponse])
      .summary("List feature flags")
      .description("List feature flags for a project with optional search and pagination")

  /** Get flag by ID. Input: (orgId, projectId, flagId) */
  val getFlag: Endpoint[String, (OrgId, ProjectId, FeatureFlagId), ErrorResponse, FeatureFlag, Any] =
    flagsBase.get
      .in(path[FeatureFlagId]("flagId"))
      .out(jsonBody[FeatureFlag])
      .summary("Get feature flag")
      .description("Get a feature flag by ID")

  /** Create flag. Input: (orgId, projectId, flagData) */
  val createFlag: Endpoint[String, (OrgId, ProjectId, FeatureFlagData), ErrorResponse, FeatureFlagId, Any] =
    flagsBase.post
      .in(jsonBody[FeatureFlagData])
      .out(statusCode(StatusCode.Created).and(jsonBody[FeatureFlagId]))
      .summary("Create feature flag")
      .description("Create a new feature flag in a project")

  /** Update flag. Input: (orgId, projectId, flagId, flagData) */
  val updateFlag: Endpoint[String, (OrgId, ProjectId, FeatureFlagId, FeatureFlagData), ErrorResponse, Unit, Any] =
    flagsBase.put
      .in(path[FeatureFlagId]("flagId"))
      .in(jsonBody[FeatureFlagData])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update feature flag")
      .description("Update an existing feature flag")

  /** Delete flag. Input: (orgId, projectId, flagId) */
  val deleteFlag: Endpoint[String, (OrgId, ProjectId, FeatureFlagId), ErrorResponse, Unit, Any] =
    flagsBase.delete
      .in(path[FeatureFlagId]("flagId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete feature flag")
      .description("Delete a feature flag")

  /** List soft-deleted flags. Input: (orgId, projectId, search, limit, offset) */
  val listDeletedFlags: Endpoint[
    String,
    (OrgId, ProjectId, Option[String], Option[Int], Option[Int]),
    ErrorResponse,
    PaginatedDeletedFlagsResponse,
    Any,
  ] =
    flagsBase.get
      .in("deleted")
      .in(query[Option[String]]("search"))
      .in(query[Option[Int]]("limit"))
      .in(query[Option[Int]]("offset"))
      .out(jsonBody[PaginatedDeletedFlagsResponse])
      .summary("List deleted flags")
      .description("List soft-deleted feature flags with optional search and pagination")

  /** Restore a soft-deleted flag. Input: (orgId, projectId, flagId) */
  val restoreFlag: Endpoint[String, (OrgId, ProjectId, FeatureFlagId), ErrorResponse, Unit, Any] =
    flagsBase.post
      .in(path[FeatureFlagId]("flagId") / "restore")
      .out(statusCode(StatusCode.NoContent))
      .summary("Restore deleted flag")
      .description("Restore a soft-deleted feature flag")

  val all = List(listFlags, listDeletedFlags, getFlag, createFlag, updateFlag, deleteFlag, restoreFlag)
}
