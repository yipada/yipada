package yipada.admin.http.server

import cats.effect.std.UUIDGen
import cats.effect.{Async, Clock}
import cats.syntax.all.*
import cats.~>
import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.{
  DeliveryTask,
  DestinationType,
  EnvironmentRepo,
  EventDeliveryRepo,
  EventDestinationRepo,
  ProjectWebhook,
  ProjectWebhookWrite,
}
import yipada.admin.events.{
  DeliveryPermanentFailure,
  DeliveryRetryableFailure,
  DeliverySuccess,
  EventDeliverySender,
  EventType,
}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.WebhookEndpoints
import yipada.admin.http.endpoints.WebhookEndpoints.{
  CreateWebhookRequest,
  DeliveryAttemptResponse,
  DeliveryLogEntryResponse,
  PaginatedDeliveryLogResponse,
  UpdateWebhookRequest,
  WebhookAbortRotationResponse,
  WebhookCompleteRotationResponse,
  WebhookDraftTestRequest,
  WebhookResponse,
  WebhookSecretResponse,
  WebhookSecretRotationStatus,
  WebhookTestResponse,
}
import yipada.core.db.RepositoryError
import yipada.core.model.{EnvId, OrgId, ProjectId}

import java.security.SecureRandom
import java.time.Instant
import java.util.Base64

class WebhookServerEndpoints[F[_]: Async: UUIDGen](
    repo: EventDestinationRepo[ConnectionIO],
    deliveryRepo: EventDeliveryRepo[ConnectionIO],
    environmentRepo: EnvironmentRepo[ConnectionIO],
    eventDeliverySender: EventDeliverySender[F],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    allowLocalUrls: Boolean = false,
) {
  private val secureRandom            = new SecureRandom()
  private val defaultDeliveryLogLimit = 50
  private val maxDeliveryLogLimit     = 200

  val listProjectWebhooks: ServerEndpoint[Any, F] =
    WebhookEndpoints.listProjectWebhooks
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.listProjectWebhooks(orgId, projectId)).map { webhooks =>
            webhooks.traverse(toResponse) match {
              case Right(data) => Right(data)
              case Left(err)   => Left(ErrorResponse(err))
            }
          }
        }
      }

  val getProjectWebhook: ServerEndpoint[Any, F] =
    WebhookEndpoints.getProjectWebhook
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.getProjectWebhook(orgId, projectId, webhookId)).map {
            case None          => Left(ErrorResponse("Not found"))
            case Some(webhook) =>
              toResponse(webhook) match {
                case Right(data) => Right(data)
                case Left(err)   => Left(ErrorResponse(err))
              }
          }
        }
      }

  val createProjectWebhook: ServerEndpoint[Any, F] =
    WebhookEndpoints.createProjectWebhook
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, request) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          validateCreateRequest(orgId, projectId, request).flatMap {
            case Left(err) => Async[F].pure(Left(err))
            case Right(_)  =>
              generateSigningSecret().flatMap { signingSecret =>
                transact(
                  repo.createProjectWebhook(orgId, toWrite(projectId, user.id, request, signingSecret))
                ).flatMap {
                  case Left(_: RepositoryError.UniqueConstraintViolation) =>
                    Async[F].pure(Left(ErrorResponse(s"Webhook with name '${request.name}' already exists")))
                  case Left(_: RepositoryError.ForeignKeyViolation) =>
                    Async[F].pure(Left(ErrorResponse("Environment not found")))
                  case Left(err) =>
                    Async[F].pure(Left(ErrorResponse(err.userMessage)))
                  case Right(webhookId) =>
                    transact(repo.getProjectWebhook(orgId, projectId, webhookId)).map {
                      case None          => Left(ErrorResponse("Not found"))
                      case Some(webhook) =>
                        toResponse(webhook) match {
                          case Right(data) => Right(data)
                          case Left(err)   => Left(ErrorResponse(err))
                        }
                    }
                }
              }
          }
        }
      }

  val updateProjectWebhook: ServerEndpoint[Any, F] =
    WebhookEndpoints.updateProjectWebhook
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId, request) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.getProjectWebhook(orgId, projectId, webhookId)).flatMap {
            case None           => Async[F].pure(Left(ErrorResponse("Not found")))
            case Some(existing) =>
              validateUpdateRequest(orgId, projectId, request).flatMap {
                case Left(err) => Async[F].pure(Left(err))
                case Right(_)  =>
                  val write = toWrite(
                    projectId = projectId,
                    userId = user.id,
                    request = request,
                    existingSecret = existing.secretCurrent,
                  )
                  transact(repo.updateProjectWebhook(orgId, projectId, webhookId, write)).map {
                    case Left(_: RepositoryError.UniqueConstraintViolation) =>
                      Left(ErrorResponse(s"Webhook with name '${request.name}' already exists"))
                    case Left(_: RepositoryError.ForeignKeyViolation) =>
                      Left(ErrorResponse("Environment not found"))
                    case Left(err) =>
                      Left(ErrorResponse(err.userMessage))
                    case Right(true)  => Right(())
                    case Right(false) => Left(ErrorResponse("Not found"))
                  }
              }
          }
        }
      }

  val deleteProjectWebhook: ServerEndpoint[Any, F] =
    WebhookEndpoints.deleteProjectWebhook
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.deleteProjectWebhook(orgId, projectId, webhookId)).map {
            case true  => Right(())
            case false => Left(ErrorResponse("Not found"))
          }
        }
      }

  val rotateProjectWebhookSecret: ServerEndpoint[Any, F] =
    WebhookEndpoints.rotateProjectWebhookSecret
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId, request) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          val leewayHours = request.leewayHours.getOrElse(24)
          if leewayHours <= 0 then Async[F].pure(Left(ErrorResponse("leewayHours must be > 0")))
          else
            transact(repo.getProjectWebhook(orgId, projectId, webhookId)).flatMap {
              case None    => Async[F].pure(Left(ErrorResponse("Not found")))
              case Some(_) =>
                generateSigningSecret().flatMap { secret =>
                  transact(repo.rotateProjectWebhookSecret(orgId, projectId, webhookId, secret, leewayHours)).flatMap {
                    case Left(err) =>
                      Async[F].pure(Left(ErrorResponse(err.userMessage)))
                    case Right(false) =>
                      Async[F].pure(Left(ErrorResponse("Not found")))
                    case Right(true) =>
                      Clock[F].realTimeInstant.map { now =>
                        val oldSecretValidUntil = now.plusSeconds(leewayHours.toLong * 3600L)
                        Right(
                          WebhookSecretResponse(
                            signingSecret = secret,
                            rotation = Some(WebhookSecretRotationStatus(oldSecretValidUntil = oldSecretValidUntil)),
                          )
                        )
                      }
                  }
                }
            }
        }
      }

  val abortProjectWebhookSecretRotation: ServerEndpoint[Any, F] =
    WebhookEndpoints.abortProjectWebhookSecretRotation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          Clock[F].realTimeInstant.flatMap { now =>
            transact(repo.getProjectWebhook(orgId, projectId, webhookId)).flatMap {
              case None                                             => Async[F].pure(Left(ErrorResponse("Not found")))
              case Some(webhook) if !isRotationActive(webhook, now) =>
                Async[F].pure(Left(ErrorResponse("No rotation in progress")))
              case Some(_) =>
                transact(repo.abortProjectWebhookSecretRotation(orgId, projectId, webhookId)).map {
                  case Left(err) =>
                    Left(ErrorResponse(err.userMessage))
                  case Right(false) =>
                    Left(ErrorResponse("No rotation in progress"))
                  case Right(true) =>
                    Right(WebhookAbortRotationResponse(success = true))
                }
            }
          }
        }
      }

  val completeProjectWebhookSecretRotation: ServerEndpoint[Any, F] =
    WebhookEndpoints.completeProjectWebhookSecretRotation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          Clock[F].realTimeInstant.flatMap { now =>
            transact(repo.getProjectWebhook(orgId, projectId, webhookId)).flatMap {
              case None                                             => Async[F].pure(Left(ErrorResponse("Not found")))
              case Some(webhook) if !isRotationActive(webhook, now) =>
                Async[F].pure(Left(ErrorResponse("No rotation in progress")))
              case Some(_) =>
                transact(repo.completeProjectWebhookSecretRotation(orgId, projectId, webhookId)).map {
                  case Left(err) =>
                    Left(ErrorResponse(err.userMessage))
                  case Right(false) =>
                    Left(ErrorResponse("No rotation in progress"))
                  case Right(true) =>
                    Right(WebhookCompleteRotationResponse(success = true))
                }
            }
          }
        }
      }

  val getProjectWebhookSecret: ServerEndpoint[Any, F] =
    WebhookEndpoints.getProjectWebhookSecret
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          Clock[F].realTimeInstant.flatMap { now =>
            transact(repo.getProjectWebhook(orgId, projectId, webhookId)).map {
              case None =>
                Left(ErrorResponse("Not found"))
              case Some(webhook) =>
                Right(toSecretResponse(webhook, now))
            }
          }
        }
      }

  val testProjectWebhook: ServerEndpoint[Any, F] =
    WebhookEndpoints.testProjectWebhook
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.getProjectWebhook(orgId, projectId, webhookId)).flatMap {
            case None          => Async[F].pure(Left(ErrorResponse("Not found")))
            case Some(webhook) =>
              toWebhookTestTask(webhook).flatMap(eventDeliverySender.send).attempt.map {
                case Left(error) =>
                  Left(ErrorResponse(s"Failed to Send Ping: ${Option(error.getMessage).getOrElse("unknown error")}"))
                case Right(result) =>
                  Right(toWebhookTestResponse(result))
              }
          }
        }
      }

  val testProjectWebhookDraft: ServerEndpoint[Any, F] =
    WebhookEndpoints.testProjectWebhookDraft
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, request) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          validateDraftTestRequest(request) match {
            case Left(err) => Async[F].pure(Left(err))
            case Right(_)  =>
              val signingSecretF =
                request.signingSecret match {
                  case Some(value) if value.trim.nonEmpty => Async[F].pure(value.trim)
                  case _                                  => generateSigningSecret()
                }
              signingSecretF.flatMap { signingSecret =>
                toWebhookDraftTestTask(orgId, request, signingSecret).flatMap(eventDeliverySender.send).attempt.map {
                  case Left(error) =>
                    Left(ErrorResponse(s"Failed to Send Ping: ${Option(error.getMessage).getOrElse("unknown error")}"))
                  case Right(result) =>
                    Right(toWebhookTestResponse(result))
                }
              }
          }
        }
      }

  val listWebhookDeliveries: ServerEndpoint[Any, F] =
    WebhookEndpoints.listWebhookDeliveries
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId, limit, offset) =>
        validateDeliveryLogPagination(limit, offset) match {
          case Left(err)                                => Async[F].pure(Left(err))
          case Right((validatedLimit, validatedOffset)) =>
            permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
              transact(repo.getProjectWebhook(orgId, projectId, webhookId)).flatMap {
                case None    => Async[F].pure(Left(ErrorResponse("Not found")))
                case Some(_) =>
                  transact(
                    deliveryRepo.listDeliveriesForDestination(webhookId, validatedLimit, validatedOffset)
                  ).map { case (items, total) =>
                    Right(
                      PaginatedDeliveryLogResponse(
                        items = items.map(e =>
                          DeliveryLogEntryResponse(
                            id = e.id,
                            deliveryId = e.deliveryId,
                            eventId = e.eventId,
                            eventType = e.eventType,
                            status = e.status.dbKey,
                            attemptCount = e.attemptCount,
                            lastHttpStatus = e.lastHttpStatus,
                            lastError = e.lastError,
                            createdAt = e.createdAt,
                            updatedAt = e.updatedAt,
                          )
                        ),
                        total = total,
                      )
                    )
                  }
              }
            }
        }
      }

  val listWebhookDeliveryAttempts: ServerEndpoint[Any, F] =
    WebhookEndpoints.listWebhookDeliveryAttempts
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, webhookId, deliveryId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Manage) {
          transact(repo.getProjectWebhook(orgId, projectId, webhookId)).flatMap {
            case None    => Async[F].pure(Left(ErrorResponse("Not found")))
            case Some(_) =>
              transact(deliveryRepo.listAttemptsForDelivery(deliveryId, webhookId)).map { attempts =>
                Right(
                  attempts.map(a =>
                    DeliveryAttemptResponse(
                      id = a.id,
                      attemptNo = a.attemptNo,
                      startedAt = a.startedAt,
                      finishedAt = a.finishedAt,
                      durationMs = a.durationMs,
                      responseStatus = a.responseStatus,
                      errorClass = a.errorClass,
                      errorMessage = a.errorMessage,
                    )
                  )
                )
              }
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] =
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

  private def validateCreateRequest(
      orgId: OrgId,
      projectId: ProjectId,
      request: CreateWebhookRequest,
  ): F[Either[ErrorResponse, Unit]] =
    (for {
      _ <- validateCommonFields(
        name = request.name,
        url = request.url,
        eventTypes = request.eventTypes,
        timeoutMs = request.timeoutMs,
        maxAttempts = request.maxAttempts,
      )
    } yield ()).pure[F].flatMap {
      case Left(err) => Async[F].pure(Left(err))
      case Right(_)  => validateEnvironment(orgId, projectId, request.environmentId)
    }

  private def validateUpdateRequest(
      orgId: OrgId,
      projectId: ProjectId,
      request: UpdateWebhookRequest,
  ): F[Either[ErrorResponse, Unit]] =
    (for {
      _ <- validateCommonFields(
        name = request.name,
        url = request.url,
        eventTypes = request.eventTypes,
        timeoutMs = request.timeoutMs,
        maxAttempts = request.maxAttempts,
      )
      _ <- request.signingSecret match {
        case Some(value) if value.trim.isEmpty => Left(ErrorResponse("signingSecret cannot be empty"))
        case _                                 => Right(())
      }
    } yield ()).pure[F].flatMap {
      case Left(err) => Async[F].pure(Left(err))
      case Right(_)  => validateEnvironment(orgId, projectId, request.environmentId)
    }

  private def validateCommonFields(
      name: String,
      url: String,
      eventTypes: List[EventType],
      timeoutMs: Option[Int],
      maxAttempts: Option[Int],
  ): Either[ErrorResponse, Unit] =
    if name.trim.isEmpty then Left(ErrorResponse("name cannot be empty"))
    else if url.trim.isEmpty then Left(ErrorResponse("url cannot be empty"))
    else
      validateWebhookUrl(url).flatMap { _ =>
        if eventTypes.isEmpty then Left(ErrorResponse("eventTypes cannot be empty"))
        else if timeoutMs.exists(_ <= 0) then Left(ErrorResponse("timeoutMs must be > 0"))
        else if maxAttempts.exists(_ <= 0) then Left(ErrorResponse("maxAttempts must be > 0"))
        else Right(())
      }

  private def validateDraftTestRequest(request: WebhookDraftTestRequest): Either[ErrorResponse, Unit] =
    if request.url.trim.isEmpty then Left(ErrorResponse("url cannot be empty"))
    else
      validateWebhookUrl(request.url).flatMap { _ =>
        if request.signingSecret.exists(_.trim.isEmpty) then Left(ErrorResponse("signingSecret cannot be empty"))
        else if request.timeoutMs.exists(_ <= 0) then Left(ErrorResponse("timeoutMs must be > 0"))
        else Right(())
      }

  private def validateWebhookUrl(url: String): Either[ErrorResponse, Unit] =
    try {
      val uri    = new java.net.URI(url.trim)
      val scheme = Option(uri.getScheme).map(_.toLowerCase)
      val host   = Option(uri.getHost).map(_.toLowerCase).getOrElse("")

      if scheme.isEmpty then Left(ErrorResponse("url must include a scheme (https)"))
      else if !scheme.contains("https") && !scheme.contains("http") then
        Left(ErrorResponse("url scheme must be http or https"))
      else if host.isEmpty then Left(ErrorResponse("url must include a host"))
      else if isBlockedHost(host) then Left(ErrorResponse("url host is not allowed"))
      else Right(())
    } catch {
      case _: java.net.URISyntaxException => Left(ErrorResponse("url is not a valid URL"))
    }

  private def isBlockedHost(host: String): Boolean =
    yipada.admin.events.WebhookUrlGuard.isBlockedHost(host, allowLocalUrls)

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

  private def toWrite(
      projectId: ProjectId,
      userId: yipada.core.model.UserId,
      request: CreateWebhookRequest,
      signingSecret: String,
  ): ProjectWebhookWrite =
    ProjectWebhookWrite(
      name = request.name.trim,
      projectId = projectId,
      environmentId = request.environmentId,
      configJson = encodeConfig(request.url, request.headers.getOrElse(Map.empty)),
      enabled = request.enabled.getOrElse(true),
      secretCurrent = signingSecret,
      timeoutMs = request.timeoutMs.getOrElse(5000),
      maxAttempts = request.maxAttempts,
      eventTypes = normalizeEventTypes(request.eventTypes),
      createdBy = userId,
    )

  private def toWrite(
      projectId: ProjectId,
      userId: yipada.core.model.UserId,
      request: UpdateWebhookRequest,
      existingSecret: String,
  ): ProjectWebhookWrite =
    ProjectWebhookWrite(
      name = request.name.trim,
      projectId = projectId,
      environmentId = request.environmentId,
      configJson = encodeConfig(request.url, request.headers.getOrElse(Map.empty)),
      enabled = request.enabled.getOrElse(true),
      secretCurrent = request.signingSecret.map(_.trim).getOrElse(existingSecret),
      timeoutMs = request.timeoutMs.getOrElse(5000),
      maxAttempts = request.maxAttempts,
      eventTypes = normalizeEventTypes(request.eventTypes),
      createdBy = userId,
    )

  private def normalizeEventTypes(eventTypes: List[EventType]): List[EventType] =
    eventTypes.distinct.sortBy(_.dbKey)

  private def encodeConfig(url: String, headers: Map[String, String]): String =
    Json
      .obj(
        "url"     -> url.asJson,
        "headers" -> headers.asJson,
      )
      .noSpaces

  private def decodeConfig(configJson: String): Either[String, (String, Map[String, String])] =
    parse(configJson).leftMap(_.message).flatMap { json =>
      val c = json.hcursor
      for {
        url <- c.get[String]("url").leftMap(_.message)
      } yield (url, c.get[Map[String, String]]("headers").toOption.getOrElse(Map.empty))
    }

  private def toResponse(webhook: ProjectWebhook): Either[String, WebhookResponse] =
    decodeConfig(webhook.configJson).map { case (url, headers) =>
      WebhookResponse(
        id = webhook.id,
        name = webhook.name,
        url = url,
        headers = headers,
        eventTypes = webhook.eventTypes,
        environmentId = webhook.environmentId,
        enabled = webhook.enabled,
        disabledBySystem = webhook.disabledBySystem,
        disabledReason = webhook.disabledReason,
        disabledAt = webhook.disabledAt,
        timeoutMs = webhook.timeoutMs,
        maxAttempts = webhook.maxAttempts,
      )
    }

  private def generateSigningSecret(): F[String] =
    Async[F].delay {
      val bytes = Array.ofDim[Byte](32)
      secureRandom.nextBytes(bytes)
      s"whsec_${Base64.getUrlEncoder.withoutPadding().encodeToString(bytes)}"
    }

  private def toWebhookTestTask(webhook: ProjectWebhook): F[DeliveryTask] =
    for {
      now        <- Clock[F].realTimeInstant
      eventId    <- UUIDGen[F].randomUUID.map(id => s"evt_test_${id.toString.replace("-", "")}")
      deliveryId <- UUIDGen[F].randomUUID.map(id => s"dlv_test_${id.toString.replace("-", "")}")
    } yield {
      val payload = Json
        .obj(
          "type"      -> "webhook.ping".asJson,
          "message"   -> "Test event from Yipada".asJson,
          "sentAt"    -> now.toString.asJson,
          "webhookId" -> webhook.id.asJson,
        )
        .noSpaces

      DeliveryTask(
        id = 0L,
        deliveryId = deliveryId,
        eventOutboxId = 0L,
        eventId = eventId,
        orgId = webhook.orgId,
        eventType = "webhook.ping",
        occurredAt = now,
        eventPayloadJson = payload,
        eventVersion = 1,
        payloadSchemaVersion = 1,
        destinationId = webhook.id,
        destinationType = DestinationType.WebhookHttp,
        destinationConfigJson = webhook.configJson,
        secretCurrent = webhook.secretCurrent,
        secretPrevious = webhook.secretPrevious,
        oldSecretValidUntil = webhook.oldSecretValidUntil,
        timeoutMs = webhook.timeoutMs,
        maxAttempts = webhook.maxAttempts.getOrElse(1),
        attemptCount = 1,
      )
    }

  private def toWebhookDraftTestTask(
      orgId: OrgId,
      request: WebhookDraftTestRequest,
      signingSecret: String,
  ): F[DeliveryTask] =
    for {
      now        <- Clock[F].realTimeInstant
      eventId    <- UUIDGen[F].randomUUID.map(id => s"evt_test_${id.toString.replace("-", "")}")
      deliveryId <- UUIDGen[F].randomUUID.map(id => s"dlv_test_${id.toString.replace("-", "")}")
    } yield {
      val payload = Json
        .obj(
          "type"    -> "webhook.ping".asJson,
          "message" -> "Test event from Yipada".asJson,
          "sentAt"  -> now.toString.asJson,
        )
        .noSpaces

      DeliveryTask(
        id = 0L,
        deliveryId = deliveryId,
        eventOutboxId = 0L,
        eventId = eventId,
        orgId = orgId,
        eventType = "webhook.ping",
        occurredAt = now,
        eventPayloadJson = payload,
        eventVersion = 1,
        payloadSchemaVersion = 1,
        destinationId = 0,
        destinationType = DestinationType.WebhookHttp,
        destinationConfigJson = encodeConfig(request.url.trim, request.headers.getOrElse(Map.empty)),
        secretCurrent = signingSecret,
        secretPrevious = None,
        oldSecretValidUntil = None,
        timeoutMs = request.timeoutMs.getOrElse(5000),
        maxAttempts = 1,
        attemptCount = 1,
      )
    }

  private def toSecretResponse(webhook: ProjectWebhook, now: Instant): WebhookSecretResponse =
    WebhookSecretResponse(
      signingSecret = webhook.secretCurrent,
      rotation = rotationStatus(webhook, now),
    )

  private def rotationStatus(webhook: ProjectWebhook, now: Instant): Option[WebhookSecretRotationStatus] =
    webhook.secretPrevious.flatMap { _ =>
      webhook.oldSecretValidUntil.flatMap { oldSecretValidUntil =>
        if now.isBefore(oldSecretValidUntil) then Some(WebhookSecretRotationStatus(oldSecretValidUntil))
        else None
      }
    }

  private def isRotationActive(webhook: ProjectWebhook, now: Instant): Boolean =
    rotationStatus(webhook, now).nonEmpty

  private def validateDeliveryLogPagination(
      limit: Option[Int],
      offset: Option[Int],
  ): Either[ErrorResponse, (Int, Int)] = {
    val resolvedLimit  = limit.getOrElse(defaultDeliveryLogLimit)
    val resolvedOffset = offset.getOrElse(0)
    if resolvedLimit <= 0 then Left(ErrorResponse("limit must be > 0"))
    else if resolvedLimit > maxDeliveryLogLimit then Left(ErrorResponse(s"limit must be <= $maxDeliveryLogLimit"))
    else if resolvedOffset < 0 then Left(ErrorResponse("offset must be >= 0"))
    else Right((resolvedLimit, resolvedOffset))
  }

  private def toWebhookTestResponse(result: yipada.admin.events.DeliveryResult): WebhookTestResponse =
    result match {
      case success: DeliverySuccess =>
        WebhookTestResponse(
          success = true,
          statusCode = success.statusCode,
          result = "success",
          message = success.message,
        )
      case retryable: DeliveryRetryableFailure =>
        WebhookTestResponse(
          success = false,
          statusCode = retryable.statusCode,
          result = "retryable_failure",
          message = retryable.message,
        )
      case permanent: DeliveryPermanentFailure =>
        WebhookTestResponse(
          success = false,
          statusCode = permanent.statusCode,
          result = "permanent_failure",
          message = permanent.message,
        )
    }
}
