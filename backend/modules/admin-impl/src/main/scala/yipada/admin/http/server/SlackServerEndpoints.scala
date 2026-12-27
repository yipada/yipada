package yipada.admin.http.server

import cats.effect.std.UUIDGen
import cats.effect.{Async, Clock}
import cats.syntax.all.*
import cats.~>
import io.circe.Json
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import sttp.model.StatusCode
import sttp.model.headers.CookieValueWithMeta
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser, OAuthStateService, SlackOAuthService}
import yipada.admin.db.{
  DeliveryTask,
  DestinationType,
  EnvironmentRepo,
  EventDestinationRepo,
  SlackDestination,
  SlackDestinationUpdate,
  SlackDestinationWrite,
}
import yipada.admin.events.{
  DeliveryPermanentFailure,
  DeliveryRetryableFailure,
  DeliverySuccess,
  EventType,
  SlackIncomingWebhookSender,
}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.SlackEndpoints
import yipada.admin.http.endpoints.SlackEndpoints.{
  SlackInstallUrlResponse,
  SlackIntegrationResponse,
  SlackTestResponse,
  UpdateSlackIntegrationRequest,
}
import yipada.core.model.{EnvId, OrgId, ProjectId}

class SlackServerEndpoints[F[_]: Async: UUIDGen: Logger](
    repo: EventDestinationRepo[ConnectionIO],
    environmentRepo: EnvironmentRepo[ConnectionIO],
    slackSender: SlackIncomingWebhookSender[F],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    slackOAuthService: Option[SlackOAuthService[F]],
    oauthStateService: OAuthStateService[F],
    frontendUrl: String,
    bindingCookie: String => CookieValueWithMeta,
) {

  private val logger = Logger[F]

  private val allowedEventTypes: Set[EventType] = Set(
    EventType.FlagCreated,
    EventType.FlagUpdated,
    EventType.FlagDeleted,
    EventType.FlagRulesCreated,
    EventType.FlagRulesUpdated,
  )

  val listSlackIntegrations: ServerEndpoint[Any, F] =
    SlackEndpoints.listSlackIntegrations
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.listSlackDestinations(orgId, projectId)).map { destinations =>
            Right(destinations.map(toResponse))
          }
        }
      }

  val getSlackIntegration: ServerEndpoint[Any, F] =
    SlackEndpoints.getSlackIntegration
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, slackId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.getSlackDestination(orgId, projectId, slackId)).map {
            case None       => Left(ErrorResponse("Not found"))
            case Some(dest) => Right(toResponse(dest))
          }
        }
      }

  // Always served, so an instance without a Slack app answers with the reason instead of "Method Not Allowed"
  val installSlackIntegration: ServerEndpoint[Any, F] =
    SlackEndpoints.installSlackIntegration
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          slackOAuthService match {
            case None =>
              Async[F].pure(
                Left(
                  ErrorResponse(
                    "Slack is not set up on this server. Ask your administrator to configure the Slack app credentials."
                  )
                )
              )
            case Some(service) =>
              val payload = Map(
                "org_id"     -> orgId.value.toString,
                "project_id" -> projectId.value.toString,
                "user_id"    -> user.id.value.toString,
              )
              oauthStateService.generateBoundState(payload).map { case (state, binding) =>
                Right((SlackInstallUrlResponse(service.generateAuthUrl(state)), bindingCookie(binding)))
              }
          }
        }
      }

  val slackOAuthCallback: Option[ServerEndpoint[Any, F]] =
    slackOAuthService.map { service =>
      SlackEndpoints.slackOAuthCallback.serverLogic { case (code, state, binding) =>
        (for {
          payloadOpt <- oauthStateService.validateBoundState(state, binding)
          payload    <- payloadOpt match {
            case Some(p) => Async[F].pure(p)
            case None    => Async[F].raiseError[Map[String, String]](new Exception("Invalid or expired state"))
          }
          orgId     = OrgId.applyUnsafe(payload("org_id").toInt)
          projectId = ProjectId.applyUnsafe(payload("project_id").toInt)
          userId    = yipada.core.model.UserId.applyUnsafe(payload("user_id").toInt)

          result <- service.exchangeCode(code).flatMap {
            case Left(err) =>
              Async[F]
                .raiseError[(OrgId, ProjectId, yipada.core.model.UserId, yipada.admin.auth.SlackOAuthResponse)](
                  new Exception(s"Slack OAuth failed: $err")
                )
            case Right(resp) =>
              Async[F].pure((orgId, projectId, userId, resp))
          }
          (_, _, _, slackResp) = result

          channelName   = slackResp.incomingWebhook.channel.stripPrefix("#")
          defaultName   = s"Slack - #$channelName"
          allEventTypes = allowedEventTypes.toList.sortBy(_.dbKey)

          write = SlackDestinationWrite(
            name = defaultName,
            projectId = projectId,
            environmentId = None,
            webhookUrl = slackResp.incomingWebhook.url,
            enabled = true,
            eventTypes = allEventTypes,
            createdBy = userId,
            teamId = Some(slackResp.teamId),
            teamName = Some(slackResp.teamName),
            channelId = Some(slackResp.incomingWebhook.channelId),
            channelName = Some(channelName),
          )

          createResult <- transact(repo.createSlackDestination(orgId, write))
          newId        <- createResult match {
            case Right(id) => Async[F].pure(id)
            case Left(err) => Async[F].raiseError[Int](new Exception(s"Failed to create: ${err.userMessage}"))
          }

          redirectUrl =
            s"$frontendUrl/orgs/${orgId.value}/projects/${projectId.value}/integrations/slack/$newId/edit?installed=true"
          _ <- logger.info(s"Slack OAuth: created integration $newId for project ${projectId.value}")
        } yield Right((StatusCode.Found, redirectUrl))).handleErrorWith { error =>
          logger.error(error)("Slack OAuth callback failed") >>
            oauthStateService.validateStateWithPayload(state).map { payloadOpt =>
              val errorMsg   = java.net.URLEncoder.encode(Option(error.getMessage).getOrElse("Unknown error"), "UTF-8")
              val (oid, pid) = payloadOpt
                .map(p => (p.getOrElse("org_id", "0"), p.getOrElse("project_id", "0")))
                .getOrElse(("0", "0"))
              val errorUrl = s"$frontendUrl/orgs/$oid/projects/$pid/integrations/slack?error=$errorMsg"
              Right((StatusCode.Found, errorUrl))
            }
        }
      }
    }

  val slackInteractivity: ServerEndpoint[Any, F] =
    SlackEndpoints.slackInteractivity.serverLogic { _ =>
      Async[F].pure(Right(()))
    }

  val updateSlackIntegration: ServerEndpoint[Any, F] =
    SlackEndpoints.updateSlackIntegration
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, slackId, request) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          validateUpdateRequest(orgId, projectId, request).flatMap {
            case Left(err) => Async[F].pure(Left(err))
            case Right(_)  =>
              val update = toUpdate(projectId, request)
              transact(repo.updateSlackDestination(orgId, projectId, slackId, update)).map {
                case Left(_: yipada.core.db.RepositoryError.UniqueConstraintViolation) =>
                  Left(ErrorResponse(s"Slack integration with name '${request.name}' already exists"))
                case Left(_: yipada.core.db.RepositoryError.ForeignKeyViolation) =>
                  Left(ErrorResponse("Environment not found"))
                case Left(err)    => Left(ErrorResponse(err.userMessage))
                case Right(true)  => Right(())
                case Right(false) => Left(ErrorResponse("Not found"))
              }
          }
        }
      }

  val deleteSlackIntegration: ServerEndpoint[Any, F] =
    SlackEndpoints.deleteSlackIntegration
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, slackId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.deleteSlackDestination(orgId, projectId, slackId)).map {
            case true  => Right(())
            case false => Left(ErrorResponse("Not found"))
          }
        }
      }

  val testSlackIntegration: ServerEndpoint[Any, F] =
    SlackEndpoints.testSlackIntegration
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, slackId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.getSlackDestination(orgId, projectId, slackId)).flatMap {
            case None       => Async[F].pure(Left(ErrorResponse("Not found")))
            case Some(dest) =>
              toSlackTestTask(dest).flatMap(slackSender.send).attempt.map {
                case Left(error) =>
                  Left(ErrorResponse(s"Failed to send test: ${Option(error.getMessage).getOrElse("unknown error")}"))
                case Right(result) =>
                  Right(toTestResponse(result))
              }
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] =
    List(
      Some(listSlackIntegrations),
      Some(getSlackIntegration),
      Some(installSlackIntegration),
      Some(updateSlackIntegration),
      Some(deleteSlackIntegration),
      Some(testSlackIntegration),
      slackOAuthCallback,
      Some(slackInteractivity),
    ).flatten

  private def validateUpdateRequest(
      orgId: OrgId,
      projectId: ProjectId,
      request: UpdateSlackIntegrationRequest,
  ): F[Either[ErrorResponse, Unit]] =
    validateName(request.name).pure[F].flatMap {
      case Left(err) => Async[F].pure(Left(err))
      case Right(_)  => validateEnvironment(orgId, projectId, request.environmentId)
    }

  private def validateName(name: String): Either[ErrorResponse, Unit] =
    if name.trim.isEmpty then Left(ErrorResponse("name cannot be empty"))
    else Right(())

  private def validateEnvironment(
      orgId: OrgId,
      projectId: ProjectId,
      environmentId: Option[EnvId],
  ): F[Either[ErrorResponse, Unit]] =
    environmentId match {
      case None        => Async[F].pure(Right(()))
      case Some(envId) =>
        transact(environmentRepo.existsInOrgAndProject(orgId, projectId, envId)).map {
          case true  => Right(())
          case false => Left(ErrorResponse("Environment not found"))
        }
    }

  private def toUpdate(
      projectId: ProjectId,
      request: UpdateSlackIntegrationRequest,
  ): SlackDestinationUpdate =
    SlackDestinationUpdate(
      name = request.name.trim,
      projectId = projectId,
      environmentId = request.environmentId,
      enabled = request.enabled.getOrElse(true),
      eventTypes = allowedEventTypes.toList.sortBy(_.dbKey),
    )

  private def toResponse(dest: SlackDestination): SlackIntegrationResponse =
    SlackIntegrationResponse(
      id = dest.id,
      name = dest.name,
      teamName = dest.teamName,
      channelName = dest.channelName,
      eventTypes = dest.eventTypes,
      environmentId = dest.environmentId,
      enabled = dest.enabled,
      disabledBySystem = dest.disabledBySystem,
      disabledReason = dest.disabledReason,
      disabledAt = dest.disabledAt,
    )

  private def toSlackTestTask(dest: SlackDestination): F[DeliveryTask] =
    for {
      now        <- Clock[F].realTimeInstant
      eventId    <- UUIDGen[F].randomUUID.map(id => s"evt_test_${id.toString.replace("-", "")}")
      deliveryId <- UUIDGen[F].randomUUID.map(id => s"dlv_test_${id.toString.replace("-", "")}")
    } yield {
      val payload = Json
        .obj(
          "type"    -> "slack.ping".asJson,
          "message" -> "Test message from Yipada".asJson,
          "sentAt"  -> now.toString.asJson,
          "flag"    -> Json.obj(
            "id"   -> 0.asJson,
            "key"  -> "example-flag".asJson,
            "name" -> "Example Flag".asJson,
          ),
          "after" -> Json.obj(
            "name"        -> "Example Flag".asJson,
            "description" -> "This is a test message".asJson,
          ),
          "scope" -> Json.obj(
            "actor"   -> Json.obj("name" -> "Yipada".asJson),
            "org"     -> Json.obj("id" -> Json.fromInt(dest.orgId.value), "name" -> Json.Null),
            "project" -> Json.obj("id" -> Json.fromInt(dest.projectId.value), "name" -> Json.Null),
          ),
        )
        .noSpaces

      DeliveryTask(
        id = 0L,
        deliveryId = deliveryId,
        eventOutboxId = 0L,
        eventId = eventId,
        orgId = dest.orgId,
        eventType = "slack.ping",
        occurredAt = now,
        eventPayloadJson = payload,
        eventVersion = 1,
        payloadSchemaVersion = 1,
        destinationId = dest.id,
        destinationType = DestinationType.SlackIncomingWebhook,
        destinationConfigJson = Json.obj("webhookUrl" -> dest.webhookUrl.asJson).noSpaces,
        secretCurrent = "unused",
        secretPrevious = None,
        oldSecretValidUntil = None,
        timeoutMs = 10000,
        maxAttempts = 1,
        attemptCount = 1,
      )
    }

  private def toTestResponse(result: yipada.admin.events.DeliveryResult): SlackTestResponse =
    result match {
      case success: DeliverySuccess =>
        SlackTestResponse(
          success = true,
          statusCode = success.statusCode,
          result = "success",
          message = success.message,
        )
      case retryable: DeliveryRetryableFailure =>
        SlackTestResponse(
          success = false,
          statusCode = retryable.statusCode,
          result = "retryable_failure",
          message = retryable.message,
        )
      case permanent: DeliveryPermanentFailure =>
        SlackTestResponse(
          success = false,
          statusCode = permanent.statusCode,
          result = "permanent_failure",
          message = permanent.message,
        )
    }
}
