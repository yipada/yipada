package yipada.admin.http.endpoints

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import sttp.model.StatusCode
import sttp.model.headers.CookieValueWithMeta
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.events.EventType
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{EnvId, OrgId, ProjectId}

import java.time.Instant

object SlackEndpoints {

  /** Short-lived httpOnly cookie binding the install state to the browser that started the flow. */
  val bindingCookieName = "slack_binding"

  case class UpdateSlackIntegrationRequest(
      name: String,
      environmentId: Option[EnvId],
      enabled: Option[Boolean],
  )
  object UpdateSlackIntegrationRequest {
    given Codec[UpdateSlackIntegrationRequest] = deriveCodec
  }

  case class SlackIntegrationResponse(
      id: Int,
      name: String,
      teamName: Option[String],
      channelName: Option[String],
      eventTypes: List[EventType],
      environmentId: Option[EnvId],
      enabled: Boolean,
      disabledBySystem: Boolean,
      disabledReason: Option[String],
      disabledAt: Option[Instant],
  )
  object SlackIntegrationResponse {
    given Codec[SlackIntegrationResponse] = deriveCodec
  }

  case class SlackTestResponse(
      success: Boolean,
      statusCode: Option[Int],
      result: String,
      message: String,
  )
  object SlackTestResponse {
    given Codec[SlackTestResponse] = deriveCodec
  }

  case class SlackInstallUrlResponse(
      url: String
  )
  object SlackInstallUrlResponse {
    given Codec[SlackInstallUrlResponse] = deriveCodec
  }

  private val slackBase =
    orgBase.in("projects" / path[ProjectId]("projectId") / "slack-integrations").tag("Slack")

  val listSlackIntegrations: Endpoint[String, (OrgId, ProjectId), ErrorResponse, List[SlackIntegrationResponse], Any] =
    slackBase.get
      .out(jsonBody[List[SlackIntegrationResponse]])
      .summary("List Slack integrations")
      .description("List Slack incoming webhook destinations for a project")

  val getSlackIntegration: Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, SlackIntegrationResponse, Any] =
    slackBase.get
      .in(path[Int]("slackId"))
      .out(jsonBody[SlackIntegrationResponse])
      .summary("Get Slack integration")
      .description("Get a Slack incoming webhook destination by ID")

  val installSlackIntegration
      : Endpoint[String, (OrgId, ProjectId), ErrorResponse, (SlackInstallUrlResponse, CookieValueWithMeta), Any] =
    slackBase.post
      .in("install")
      .out(jsonBody[SlackInstallUrlResponse])
      .out(setCookie(bindingCookieName))
      .summary("Get Slack OAuth install URL")
      .description("Returns a Slack OAuth authorization URL to initiate the Add to Slack flow")

  val slackOAuthCallback: Endpoint[Unit, (String, String, Option[String]), ErrorResponse, (StatusCode, String), Any] =
    endpoint.get
      .in("api" / "v1" / "slack" / "oauth" / "callback")
      .in(query[String]("code"))
      .in(query[String]("state"))
      .in(cookie[Option[String]](bindingCookieName))
      .out(statusCode)
      .out(header[String]("Location"))
      .errorOut(errorOutput)
      .tag("Slack")
      .summary("Slack OAuth callback")
      .description("Handles Slack OAuth callback, creates integration, and redirects to frontend.")

  val slackInteractivity: Endpoint[Unit, String, Unit, Unit, Any] =
    endpoint.post
      .in("api" / "v1" / "slack" / "interactivity")
      .in(stringBody)
      .out(statusCode(StatusCode.Ok))
      .tag("Slack")
      .summary("Slack interactivity handler")
      .description("No-op endpoint for Slack interactivity URL configuration. Returns 200 OK.")

  val updateSlackIntegration
      : Endpoint[String, (OrgId, ProjectId, Int, UpdateSlackIntegrationRequest), ErrorResponse, Unit, Any] =
    slackBase.put
      .in(path[Int]("slackId"))
      .in(jsonBody[UpdateSlackIntegrationRequest])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update Slack integration")
      .description("Update Slack incoming webhook destination settings and subscriptions")

  val deleteSlackIntegration: Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, Unit, Any] =
    slackBase.delete
      .in(path[Int]("slackId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete Slack integration")
      .description("Delete a Slack incoming webhook destination from a project")

  val testSlackIntegration: Endpoint[String, (OrgId, ProjectId, Int), ErrorResponse, SlackTestResponse, Any] =
    slackBase.post
      .in(path[Int]("slackId") / "test")
      .out(jsonBody[SlackTestResponse])
      .summary("Send test Slack message")
      .description("Trigger an immediate test Block Kit message delivery for a Slack integration")

  val all = List(
    listSlackIntegrations,
    getSlackIntegration,
    installSlackIntegration,
    updateSlackIntegration,
    deleteSlackIntegration,
    testSlackIntegration,
    slackOAuthCallback,
    slackInteractivity,
  )
}
