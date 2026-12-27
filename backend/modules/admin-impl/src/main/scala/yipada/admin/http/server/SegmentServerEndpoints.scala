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
import yipada.admin.db.{AuditLogRepo, EventOutboxRepo, SegmentRepo}
import yipada.admin.events.EventTypes
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.SegmentEndpoints
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.{MatchType, OrgId, ProjectId, SegmentData, given}

class SegmentServerEndpoints[F[_]: Async: UUIDGen](
    repo: SegmentRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    outboxRepo: EventOutboxRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    resolveNames: (OrgId, ProjectId) => ConnectionIO[(Option[String], Option[String])] = (_, _) =>
      (none[String], none[String]).pure[ConnectionIO],
) {

  private def hasInvalidRegex(segmentData: SegmentData): Boolean =
    segmentData.rules.exists(_.conditions.exists { c =>
      c.matchType == MatchType.MatchesRegex &&
      (try { java.util.regex.Pattern.compile(c.value); false }
      catch { case _: java.util.regex.PatternSyntaxException => true })
    })

  val listSegments: ServerEndpoint[Any, F] =
    SegmentEndpoints.listSegments
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.listByProjectId(orgId, projectId)).map(Right(_))
        }
      }

  val getSegment: ServerEndpoint[Any, F] =
    SegmentEndpoints.getSegment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, segmentId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.getById(orgId, projectId, segmentId)).map {
            case Some(segment) => Right(segment)
            case None          => Left(ErrorResponse("Not found"))
          }
        }
      }

  val createSegment: ServerEndpoint[Any, F] =
    SegmentEndpoints.createSegment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, segmentData) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.SegmentManage
        ) {
          if hasInvalidRegex(segmentData) then
            Async[F].pure(Left(ErrorResponse("A segment condition has an invalid regular expression")))
          else
            for {
              eventId    <- UUIDGen[F].randomUUID.map(_.toString)
              occurredAt <- cats.effect.Clock[F].realTimeInstant
              result     <- transact {
                for {
                  result <- repo.insert(orgId, projectId, segmentData)
                  _      <- result match {
                    case Right(segmentId) =>
                      for {
                        names <- resolveNames(orgId, projectId)
                        (orgName, projectName) = names
                        _ <- auditRepo.insert(
                          organizationId = Some(orgId),
                          projectId = Some(projectId),
                          userId = user.id,
                          action = AuditAction.Create,
                          entityType = EntityType.Segment,
                          entityId = segmentId.value,
                          beforeValue = None,
                          afterValue = Some(segmentData.asJson.noSpaces),
                        )
                        _ <- OutboxEventHelper.enqueueEvent(
                          outboxRepo = outboxRepo,
                          orgId = orgId,
                          projectId = projectId,
                          environmentId = None,
                          user = user,
                          eventType = EventTypes.SegmentCreated,
                          eventId = eventId,
                          occurredAt = occurredAt,
                          resourceType = "segment",
                          resourceId = segmentId.value,
                          orgName = orgName,
                          projectName = projectName,
                          payload = Json.obj(
                            "segment" -> OutboxEventHelper.namedEntityJson(segmentId, Some(segmentData.name)),
                            "after"   -> segmentData.asJson,
                          ),
                        )
                      } yield ()
                    case Left(_) => ().pure[ConnectionIO]
                  }
                } yield result
              }
            } yield result match {
              case Right(segmentId) => Right(segmentId)
              case Left(_)          => Left(ErrorResponse(s"Segment with name '${segmentData.name}' already exists"))
            }
        }
      }

  val updateSegment: ServerEndpoint[Any, F] =
    SegmentEndpoints.updateSegment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, segmentId, segmentData) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.SegmentManage
        ) {
          if hasInvalidRegex(segmentData) then
            Async[F].pure(Left(ErrorResponse("A segment condition has an invalid regular expression")))
          else
            for {
              eventId    <- UUIDGen[F].randomUUID.map(_.toString)
              occurredAt <- cats.effect.Clock[F].realTimeInstant
              result     <- transact {
                for {
                  before <- repo.getById(orgId, projectId, segmentId)
                  result <- repo.update(orgId, projectId, segmentId, segmentData)
                  _      <- result match {
                    case Right(true) =>
                      for {
                        names <- resolveNames(orgId, projectId)
                        (orgName, projectName) = names
                        _ <- auditRepo.insert(
                          organizationId = Some(orgId),
                          projectId = Some(projectId),
                          userId = user.id,
                          action = AuditAction.Update,
                          entityType = EntityType.Segment,
                          entityId = segmentId.value,
                          beforeValue = before.map(_.data.asJson.noSpaces),
                          afterValue = Some(segmentData.asJson.noSpaces),
                        )
                        _ <- OutboxEventHelper.enqueueEvent(
                          outboxRepo = outboxRepo,
                          orgId = orgId,
                          projectId = projectId,
                          environmentId = None,
                          user = user,
                          eventType = EventTypes.SegmentUpdated,
                          eventId = eventId,
                          occurredAt = occurredAt,
                          resourceType = "segment",
                          resourceId = segmentId.value,
                          orgName = orgName,
                          projectName = projectName,
                          payload = Json.obj(
                            "segment" -> OutboxEventHelper
                              .namedEntityJson(segmentId, before.map(_.data.name).orElse(Some(segmentData.name))),
                            "before" -> before.map(_.data).asJson,
                            "after"  -> segmentData.asJson,
                          ),
                        )
                      } yield ()
                    case _ => ().pure[ConnectionIO]
                  }
                } yield result
              }
            } yield result match {
              case Right(true)  => Right(())
              case Right(false) => Left(ErrorResponse("Segment not found"))
              case Left(_)      => Left(ErrorResponse(s"Segment with name '${segmentData.name}' already exists"))
            }
        }
      }

  val deleteSegment: ServerEndpoint[Any, F] =
    SegmentEndpoints.deleteSegment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, segmentId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.SegmentManage
        ) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            deleted    <- transact {
              for {
                before  <- repo.getById(orgId, projectId, segmentId)
                deleted <- repo.delete(orgId, projectId, segmentId)
                _       <-
                  if deleted > 0 then
                    for {
                      names <- resolveNames(orgId, projectId)
                      (orgName, projectName) = names
                      _ <- auditRepo.insert(
                        organizationId = Some(orgId),
                        projectId = Some(projectId),
                        userId = user.id,
                        action = AuditAction.Delete,
                        entityType = EntityType.Segment,
                        entityId = segmentId.value,
                        beforeValue = before.map(_.data.asJson.noSpaces),
                        afterValue = None,
                      )
                      _ <- OutboxEventHelper.enqueueEvent(
                        outboxRepo = outboxRepo,
                        orgId = orgId,
                        projectId = projectId,
                        environmentId = None,
                        user = user,
                        eventType = EventTypes.SegmentDeleted,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        resourceType = "segment",
                        resourceId = segmentId.value,
                        orgName = orgName,
                        projectName = projectName,
                        payload = Json.obj(
                          "segment" -> OutboxEventHelper
                            .namedEntityJson(segmentId, before.map(_.data.name)),
                          "before" -> before.map(_.data).asJson,
                        ),
                      )
                    } yield ()
                  else ().pure[ConnectionIO]
              } yield deleted
            }
          } yield if deleted > 0 then Right(()) else Left(ErrorResponse("Not found"))
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    listSegments,
    getSegment,
    createSegment,
    updateSegment,
    deleteSegment,
  )
}
