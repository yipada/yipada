package yipada.admin.http.endpoints

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.events.EventType
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{EnvId, OrgId, ProjectId}

import java.time.Instant

object WebhookEndpoints {

  case class CreateWebhookRequest(
      name: String,
      url: String,
      headers: Option[Map[String, String]],
      eventTypes: List[EventType],
      environmentId: Option[EnvId],
      enabled: Option[Boolean],
      timeoutMs: Option[Int],
      maxAttempts: Option[Int],
  )
  object CreateWebhookRequest {
    given Codec[CreateWebhookRequest] = deriveCodec
  }

  case class UpdateWebhookRequest(
      name: String,
      url: String,
      headers: Option[Map[String, String]],
      eventTypes: List[EventType],
      environmentId: Option[EnvId],
      enabled: Option[Boolean],
      timeoutMs: Option[Int],
      maxAttempts: Option[Int],
      signingSecret: Option[String],
  )
  object UpdateWebhookRequest {
    given Codec[UpdateWebhookRequest] = deriveCodec
  }

  case class WebhookResponse(
      id: Int,
      name: String,
      url: String,
      headers: Map[String, String],
      eventTypes: List[EventType],
      environmentId: Option[EnvId],
      enabled: Boolean,
      disabledBySystem: Boolean,
      disabledReason: Option[String],
      disabledAt: Option[Instant],
      timeoutMs: Int,
      maxAttempts: Option[Int],
  )
  object WebhookResponse {
    given Codec[WebhookResponse] = deriveCodec
  }

  case class WebhookSecretRotationStatus(
      oldSecretValidUntil: Instant
  )
  object WebhookSecretRotationStatus {
    given Codec[WebhookSecretRotationStatus] = deriveCodec
  }

  case class WebhookSecretResponse(
      signingSecret: String,
      rotation: Option[WebhookSecretRotationStatus],
  )
  object WebhookSecretResponse {
    given Codec[WebhookSecretResponse] = deriveCodec
  }

  case class WebhookAbortRotationResponse(
      success: Boolean
  )
  object WebhookAbortRotationResponse {
    given Codec[WebhookAbortRotationResponse] = deriveCodec
  }

  case class WebhookCompleteRotationResponse(
      success: Boolean
  )
  object WebhookCompleteRotationResponse {
    given Codec[WebhookCompleteRotationResponse] = deriveCodec
  }

  case class RotateWebhookSecretRequest(
      leewayHours: Option[Int]
  )
  object RotateWebhookSecretRequest {
    given Codec[RotateWebhookSecretRequest] = deriveCodec
  }

  case class WebhookTestResponse(
      success: Boolean,
      statusCode: Option[Int],
      result: String,
      message: String,
  )
  object WebhookTestResponse {
    given Codec[WebhookTestResponse] = deriveCodec
  }

  case class WebhookDraftTestRequest(
      url: String,
      headers: Option[Map[String, String]],
      timeoutMs: Option[Int],
      signingSecret: Option[String],
  )
  object WebhookDraftTestRequest {
    given Codec[WebhookDraftTestRequest] = deriveCodec
  }

  case class DeliveryLogEntryResponse(
      id: Long,
      deliveryId: String,
      eventId: String,
      eventType: String,
      status: String,
      attemptCount: Int,
      lastHttpStatus: Option[Int],
      lastError: Option[String],
      createdAt: Instant,
      updatedAt: Instant,
  )
  object DeliveryLogEntryResponse {
    given Codec[DeliveryLogEntryResponse] = deriveCodec
  }

  case class PaginatedDeliveryLogResponse(
      items: List[DeliveryLogEntryResponse],
      total: Int,
  )
  object PaginatedDeliveryLogResponse {
    given Codec[PaginatedDeliveryLogResponse] = deriveCodec
  }

  case class DeliveryAttemptResponse(
      id: Long,
      attemptNo: Int,
      startedAt: Instant,
      finishedAt: Option[Instant],
      durationMs: Option[Int],
      responseStatus: Option[Int],
      errorClass: Option[String],
      errorMessage: Option[String],
  )
  object DeliveryAttemptResponse {
    given Codec[DeliveryAttemptResponse] = deriveCodec
  }

  private val webhooksBase = orgBase.in("projects" / path[ProjectId]("projectId") / "webhooks").tag("Webhooks")

  val listProjectWebhooks: Endpoint[String, (OrgId, ProjectId), ErrorResponse, List[WebhookResponse], Any] =
    webhooksBase.get
      .out(jsonBody[List[WebhookResponse]])
      .summary("List project webhooks")
      .description("List webhook destinations for a project")

  val getProjectWebhook: Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, WebhookResponse, Any] =
    webhooksBase.get
      .in(path[Int]("webhookId"))
      .out(jsonBody[WebhookResponse])
      .summary("Get project webhook")
      .description("Get a webhook destination by ID")

  val createProjectWebhook
      : Endpoint[String, (OrgId, ProjectId, CreateWebhookRequest), ErrorResponse, WebhookResponse, Any] =
    webhooksBase.post
      .in(jsonBody[CreateWebhookRequest])
      .out(statusCode(StatusCode.Created).and(jsonBody[WebhookResponse]))
      .summary("Create project webhook")
      .description("Create a webhook destination on project level with optional environment filter")

  val updateProjectWebhook: Endpoint[String, (OrgId, ProjectId, Int, UpdateWebhookRequest), ErrorResponse, Unit, Any] =
    webhooksBase.put
      .in(path[Int]("webhookId"))
      .in(jsonBody[UpdateWebhookRequest])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update project webhook")
      .description("Update webhook destination settings, subscriptions, and optional environment filter")

  val deleteProjectWebhook: Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, Unit, Any] =
    webhooksBase.delete
      .in(path[Int]("webhookId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete project webhook")
      .description("Delete a webhook destination from a project")

  val rotateProjectWebhookSecret: Endpoint[
    String,
    (OrgId, ProjectId, Int, RotateWebhookSecretRequest),
    ErrorResponse,
    WebhookSecretResponse,
    Any,
  ] =
    webhooksBase.post
      .in(path[Int]("webhookId") / "signing-secret" / "rotate")
      .in(jsonBody[RotateWebhookSecretRequest])
      .out(jsonBody[WebhookSecretResponse])
      .summary("Rotate webhook signing secret")
      .description("Rotate signing secret for an existing webhook and return the new secret")

  val abortProjectWebhookSecretRotation
      : Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, WebhookAbortRotationResponse, Any] =
    webhooksBase.post
      .in(path[Int]("webhookId") / "signing-secret" / "abort-rotation")
      .out(jsonBody[WebhookAbortRotationResponse])
      .summary("Abort webhook secret rotation")
      .description("Abort an in-progress webhook secret rotation and restore previous secret as active")

  val completeProjectWebhookSecretRotation
      : Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, WebhookCompleteRotationResponse, Any] =
    webhooksBase.post
      .in(path[Int]("webhookId") / "signing-secret" / "complete-rotation")
      .out(jsonBody[WebhookCompleteRotationResponse])
      .summary("Complete webhook secret rotation")
      .description("Immediately complete rotation by revoking old secret and signing with current secret")

  val getProjectWebhookSecret: Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, WebhookSecretResponse, Any] =
    webhooksBase.get
      .in(path[Int]("webhookId") / "signing-secret")
      .out(jsonBody[WebhookSecretResponse])
      .summary("Get webhook signing secret")
      .description("Get current signing secret for an existing webhook")

  val testProjectWebhook: Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, WebhookTestResponse, Any] =
    webhooksBase.post
      .in(path[Int]("webhookId") / "test")
      .out(jsonBody[WebhookTestResponse])
      .summary("Send test webhook event")
      .description("Trigger an immediate test ping delivery for a webhook")

  val testProjectWebhookDraft
      : Endpoint[String, (OrgId, ProjectId, WebhookDraftTestRequest), ErrorResponse, WebhookTestResponse, Any] =
    webhooksBase.post
      .in("test")
      .in(jsonBody[WebhookDraftTestRequest])
      .out(jsonBody[WebhookTestResponse])
      .summary("Send test webhook event to draft destination")
      .description("Trigger an immediate test ping delivery for unsaved webhook settings")

  val listWebhookDeliveries: Endpoint[
    String,
    (OrgId, ProjectId, Int, Option[Int], Option[Int]),
    ErrorResponse,
    PaginatedDeliveryLogResponse,
    Any,
  ] =
    webhooksBase.get
      .in(path[Int]("webhookId") / "deliveries")
      .in(query[Option[Int]]("limit"))
      .in(query[Option[Int]]("offset"))
      .out(jsonBody[PaginatedDeliveryLogResponse])
      .summary("List webhook deliveries")
      .description("List delivery history for a webhook destination")

  val listWebhookDeliveryAttempts: Endpoint[
    String,
    (OrgId, ProjectId, Int, Long),
    ErrorResponse,
    List[DeliveryAttemptResponse],
    Any,
  ] =
    webhooksBase.get
      .in(path[Int]("webhookId") / "deliveries" / path[Long]("deliveryId") / "attempts")
      .out(jsonBody[List[DeliveryAttemptResponse]])
      .summary("List delivery attempts")
      .description("List individual attempts for a specific delivery")

  val all =
    List(
      listProjectWebhooks,
      getProjectWebhook,
      createProjectWebhook,
      updateProjectWebhook,
      deleteProjectWebhook,
      rotateProjectWebhookSecret,
      abortProjectWebhookSecretRotation,
      completeProjectWebhookSecretRotation,
      getProjectWebhookSecret,
      testProjectWebhook,
      testProjectWebhookDraft,
      listWebhookDeliveries,
      listWebhookDeliveryAttempts,
    )
}
