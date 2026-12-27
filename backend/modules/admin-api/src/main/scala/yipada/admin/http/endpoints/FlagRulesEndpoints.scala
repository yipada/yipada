package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{EnvId, FeatureFlagId, FlagEnabledStatus, FlagRules, OrgId, ProjectId}

/** Endpoint definitions for Flag Rules management (org-scoped) */
object FlagRulesEndpoints {

  private val rulesBase = orgBase
    .in(
      "projects" / path[ProjectId]("projectId") / "flags" / path[FeatureFlagId]("flagId") / "environments" / path[
        EnvId
      ](
        "envId"
      ) / "rules"
    )
    .tag("Flag Rules")

  /** Get flag rules. Input: (orgId, projectId, flagId, envId) */
  val getFlagRules: Endpoint[String, (OrgId, ProjectId, FeatureFlagId, EnvId), ErrorResponse, Option[
    FlagRules
  ], Any] =
    rulesBase.get
      .out(jsonBody[Option[FlagRules]])
      .summary("Get flag rules")
      .description("Get targeting rules for a flag in a specific environment")

  /** Set flag rules. Input: (orgId, projectId, flagId, envId, rules) */
  val upsertFlagRules: Endpoint[
    String,
    (OrgId, ProjectId, FeatureFlagId, EnvId, FlagRules),
    ErrorResponse,
    Unit,
    Any,
  ] =
    rulesBase.put
      .in(jsonBody[FlagRules])
      .out(statusCode(StatusCode.NoContent))
      .summary("Set flag rules")
      .description("Create or update targeting rules for a flag in a specific environment")

  private val enabledStatusBase = orgBase
    .in("projects" / path[ProjectId]("projectId") / "flags" / "enabled-status")
    .tag("Flag Rules")

  /** Get enabled status for all flags in a project. Input: (orgId, projectId) */
  val getEnabledStatus: Endpoint[String, (OrgId, ProjectId), ErrorResponse, List[FlagEnabledStatus], Any] =
    enabledStatusBase.get
      .out(jsonBody[List[FlagEnabledStatus]])
      .summary("Get flag enabled status")
      .description("Get enabled status for all flag/environment pairs in a project")

  val all = List(getFlagRules, upsertFlagRules, getEnabledStatus)
}
