package yipada.admin.http.server

import cats.effect.Async
import cats.effect.std.UUIDGen
import cats.syntax.all.*
import cats.~>
import io.circe.Json
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.{ApiKeyRepo, AuditLogRepo, EventOutboxRepo}
import yipada.admin.events.EventTypes
import yipada.admin.http.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.ApiKeyEndpoints
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{ApiKeyData, AuditAction, EntityType}
import yipada.core.Crypto
import yipada.core.model.{EnvId, OrgId, ProjectId, given}

class ApiKeyServerEndpoints[F[_]: Async: UUIDGen](
    repo: ApiKeyRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    outboxRepo: EventOutboxRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    resolveNames: (OrgId, ProjectId, EnvId) => ConnectionIO[(Option[String], Option[String], Option[String])] =
      (_, _, _) => (none[String], none[String], none[String]).pure[ConnectionIO],
) {

  val getStatus: ServerEndpoint[Any, F] =
    ApiKeyEndpoints.getStatus
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact {
            for {
              primaryKeyOpt     <- repo.getPrimaryKey(orgId, projectId, envId)
              rotatingOutKeyOpt <- repo.getRotatingOutKey(orgId, projectId, envId)
            } yield (primaryKeyOpt, rotatingOutKeyOpt)
          }.map {
            case (Some(primaryKey), rotatingOutKeyOpt) =>
              val rotationStatus = rotatingOutKeyOpt.flatMap { rotatingOutKey =>
                rotatingOutKey.data.validUntil.map { validUntil =>
                  RotationStatus(
                    oldKeyValidUntil = validUntil,
                    newKeyUsed = primaryKey.data.lastUsedAt.isDefined,
                  )
                }
              }
              Right(
                ApiKeyStatusResponse(
                  token = primaryKey.data.token,
                  tokenPrefix = primaryKey.data.tokenPrefix,
                  lastUsedAt = primaryKey.data.lastUsedAt,
                  rotation = rotationStatus,
                )
              )
            case (None, _) =>
              Left(ErrorResponse("No API key found for environment"))
          }
        }
      }

  val rotate: ServerEndpoint[Any, F] =
    ApiKeyEndpoints.rotate
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId, request) =>
        permissionChecks.requireEnvPermission(
          user,
          orgId,
          projectId,
          envId,
        )(Action.Env.ApiKeyManage) {
          val token       = Crypto.generateToken()
          val tokenPrefix = Crypto.tokenPrefix(token)
          val leewayHours = request.leewayHours.getOrElse(24)

          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            result     <- transact {
              for {
                result <- repo.rotate(orgId, projectId, envId, token, tokenPrefix, leewayHours)
                _      <- result match {
                  case Right(rotationResult) =>
                    for {
                      names <- resolveNames(orgId, projectId, envId)
                      (orgName, projectName, envName) = names
                      _ <- auditRepo.insert(
                        organizationId = Some(orgId),
                        projectId = Some(projectId),
                        userId = user.id,
                        action = AuditAction.Update,
                        entityType = EntityType.ApiKey,
                        entityId = rotationResult.newKeyId.value,
                        beforeValue = None,
                        afterValue = Some(s"""{"action":"rotate","leewayHours":$leewayHours}"""),
                      )
                      _ <- OutboxEventHelper.enqueueEvent(
                        outboxRepo = outboxRepo,
                        orgId = orgId,
                        projectId = projectId,
                        environmentId = Some(envId),
                        user = user,
                        eventType = EventTypes.ApiKeyRotated,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        resourceType = "apikey",
                        resourceId = rotationResult.newKeyId.value,
                        orgName = orgName,
                        projectName = projectName,
                        envName = envName,
                        payload = Json.obj(
                          "leewayHours" -> leewayHours.asJson
                        ),
                      )
                    } yield ()
                  case Left(_) => ().pure[ConnectionIO]
                }
              } yield result
            }
          } yield result match {
            case Right(rotationResult) =>
              Right(
                RotateApiKeyResponse(
                  newToken = rotationResult.newToken,
                  tokenPrefix = rotationResult.newTokenPrefix,
                  oldKeyValidUntil = rotationResult.oldKeyValidUntil,
                )
              )
            case Left(err) => Left(ErrorResponse(err))
          }
        }
      }

  val abortRotation: ServerEndpoint[Any, F] =
    ApiKeyEndpoints.abortRotation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId) =>
        permissionChecks.requireEnvPermission(
          user,
          orgId,
          projectId,
          envId,
        )(Action.Env.ApiKeyManage) {
          transact {
            for {
              result <- repo.abortRotation(orgId, projectId, envId)
              _      <- result match {
                case Right(_) =>
                  auditRepo.insert(
                    organizationId = Some(orgId),
                    projectId = Some(projectId),
                    userId = user.id,
                    action = AuditAction.Update,
                    entityType = EntityType.ApiKey,
                    entityId = 0, // No specific key ID for abort
                    beforeValue = None,
                    afterValue = Some("""{"action":"abort-rotation"}"""),
                  )
                case Left(_) => ().pure[ConnectionIO]
              }
            } yield result
          }.map {
            case Right(abortResult) =>
              val warning = if (abortResult.newKeyWasUsed) {
                Some("Warning: The new key was already used by clients. Some clients may have cached it.")
              } else None
              Right(AbortRotationResponse(success = true, warning = warning))
            case Left(err) => Left(ErrorResponse(err))
          }
        }
      }

  val completeRotation: ServerEndpoint[Any, F] =
    ApiKeyEndpoints.completeRotation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId) =>
        permissionChecks.requireEnvPermission(
          user,
          orgId,
          projectId,
          envId,
        )(Action.Env.ApiKeyManage) {
          transact {
            for {
              result <- repo.completeRotation(orgId, projectId, envId)
              _      <- result match {
                case Right(_) =>
                  auditRepo.insert(
                    organizationId = Some(orgId),
                    projectId = Some(projectId),
                    userId = user.id,
                    action = AuditAction.Update,
                    entityType = EntityType.ApiKey,
                    entityId = 0, // No specific key ID for complete
                    beforeValue = None,
                    afterValue = Some("""{"action":"complete-rotation"}"""),
                  )
                case Left(_) => ().pure[ConnectionIO]
              }
            } yield result
          }.map {
            case Right(_)  => Right(CompleteRotationResponse(success = true))
            case Left(err) => Left(ErrorResponse(err))
          }
        }
      }

  /** @deprecated List API keys - kept for backwards compatibility */
  val listApiKeys: ServerEndpoint[Any, F] =
    ApiKeyEndpoints.listApiKeys
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.list(orgId, projectId, envId)).map { keys =>
            Right(keys.map(k => ApiKeyInfo(k.id, k.data.token, k.data.tokenPrefix, k.data.lastUsedAt)))
          }
        }
      }

  /** Internal method to create an API key - used during environment creation */
  def createApiKeyInternal(
      orgId: yipada.core.model.OrgId,
      projectId: yipada.core.model.ProjectId,
      envId: EnvId,
      user: AuthenticatedUser,
  ): F[Either[ErrorResponse, ApiKeyInfo]] = {
    val token       = Crypto.generateToken()
    val tokenPrefix = Crypto.tokenPrefix(token)
    val apiKeyData  = ApiKeyData(
      tokenPrefix = tokenPrefix,
      token = token,
      isPrimary = true,
      validUntil = None,
      lastUsedAt = None,
    )
    transact {
      for {
        result <- repo.createInitialKey(orgId, projectId, envId, apiKeyData)
        _      <- result match {
          case Right(keyId) =>
            auditRepo.insert(
              organizationId = Some(orgId),
              projectId = Some(projectId),
              userId = user.id,
              action = AuditAction.Create,
              entityType = EntityType.ApiKey,
              entityId = keyId.value,
              beforeValue = None,
              afterValue = Some(
                apiKeyData.copy(token = "[REDACTED]").asJson.noSpaces
              ),
            )
          case Left(_) => ().pure[ConnectionIO]
        }
      } yield result
    }.map {
      case Right(keyId) =>
        Right(
          ApiKeyInfo(
            id = keyId,
            token = token,
            tokenPrefix = tokenPrefix,
            lastUsedAt = None,
          )
        )
      case Left(_) => Left(ErrorResponse("Failed to create API key"))
    }
  }

  val all: List[ServerEndpoint[Any, F]] = List(
    getStatus,
    rotate,
    abortRotation,
    completeRotation,
    listApiKeys,
  )
}
