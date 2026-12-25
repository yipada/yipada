package yipada.admin.http.endpoints

import sttp.tapir.*
import sttp.tapir.json.circe.*
import yipada.admin.http.ContextKeySuggestion
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{OrgId, ProjectId}

/** Endpoint definitions for Context Key suggestions (project-scoped) */
object ContextKeyEndpoints {

  private val contextKeysBase =
    orgBase.in("projects" / path[ProjectId]("projectId") / "context-keys").tag("Context Keys")

  /** List context key suggestions for a project. Input: (orgId, projectId) */
  val listSuggestions: Endpoint[String, (OrgId, ProjectId), ErrorResponse, List[ContextKeySuggestion], Any] =
    contextKeysBase.get
      .out(jsonBody[List[ContextKeySuggestion]])
      .summary("List context key suggestions")
      .description("Get key suggestions from configured rules and observed evaluation contexts")

  val all = List(listSuggestions)
}
