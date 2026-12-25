package yipada.admin.http.endpoints

import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.*
import yipada.admin.http.AbortRotationResponse.given
import yipada.admin.http.ApiKeyInfo.given
import yipada.admin.http.ApiKeyStatusResponse.given
import yipada.admin.http.CompleteRotationResponse.given
import yipada.admin.http.RotateApiKeyRequest.given
import yipada.admin.http.RotateApiKeyResponse.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{EnvId, OrgId, ProjectId}

/** Endpoint definitions for API Key management (org-scoped) */
object ApiKeyEndpoints {

  private val apiKeysBase = orgBase
    .in("projects" / path[ProjectId]("projectId") / "environments" / path[EnvId]("envId") / "api-keys")
    .tag("API Keys")

  /** Get API key status. Input: (orgId, projectId, envId) */
  val getStatus: Endpoint[String, (OrgId, ProjectId, EnvId), ErrorResponse, ApiKeyStatusResponse, Any] =
    apiKeysBase.get
      .in("status")
      .out(jsonBody[ApiKeyStatusResponse])
      .summary("Get API key status")
      .description("Get current API key and rotation status for an environment")

  /** Rotate API key. Input: (orgId, projectId, envId, request) */
  val rotate
      : Endpoint[String, (OrgId, ProjectId, EnvId, RotateApiKeyRequest), ErrorResponse, RotateApiKeyResponse, Any] =
    apiKeysBase.post
      .in("rotate")
      .in(jsonBody[RotateApiKeyRequest])
      .out(jsonBody[RotateApiKeyResponse])
      .summary("Rotate API key")
      .description("Generate a new API key, keeping the old key valid during the leeway period")

  /** Abort rotation. Input: (orgId, projectId, envId) */
  val abortRotation: Endpoint[String, (OrgId, ProjectId, EnvId), ErrorResponse, AbortRotationResponse, Any] =
    apiKeysBase.post
      .in("abort-rotation")
      .out(jsonBody[AbortRotationResponse])
      .summary("Abort rotation")
      .description("Cancel an in-progress rotation and restore the old key as primary")

  /** Complete rotation immediately. Input: (orgId, projectId, envId) */
  val completeRotation: Endpoint[String, (OrgId, ProjectId, EnvId), ErrorResponse, CompleteRotationResponse, Any] =
    apiKeysBase.post
      .in("complete-rotation")
      .out(jsonBody[CompleteRotationResponse])
      .summary("Complete rotation")
      .description("Immediately revoke the old key, completing the rotation")

  /** @deprecated List API keys - kept for backwards compatibility */
  val listApiKeys: Endpoint[String, (OrgId, ProjectId, EnvId), ErrorResponse, List[ApiKeyInfo], Any] =
    apiKeysBase.get
      .out(jsonBody[List[ApiKeyInfo]])
      .summary("List API keys")
      .description("List all API keys for an environment (deprecated: use getStatus instead)")

  val all = List(getStatus, rotate, abortRotation, completeRotation, listApiKeys)
}
