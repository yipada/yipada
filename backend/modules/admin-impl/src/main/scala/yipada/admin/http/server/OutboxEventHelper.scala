package yipada.admin.http.server

import cats.syntax.all.*
import io.circe.Json
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import yipada.admin.auth.AuthenticatedUser
import yipada.admin.db.{EventOutboxRepo, OutboxEventWrite}
import yipada.admin.events.EventType
import yipada.core.model.{EntityId, EnvId, FeatureFlagId, OrgId, ProjectId}

private[server] object OutboxEventHelper {

  def namedEntityJson[A](id: A, name: Option[String])(using entityId: EntityId[A]): Json =
    Json.obj(
      "id"   -> entityId.value(id).asJson,
      "name" -> name.asJson,
    )

  def flagJson(flagId: FeatureFlagId, key: Option[String], name: Option[String])(using
      entityId: EntityId[FeatureFlagId]
  ): Json =
    Json.obj(
      "id"   -> entityId.value(flagId).asJson,
      "key"  -> key.asJson,
      "name" -> name.asJson,
    )

  private def actorJson(user: AuthenticatedUser): Json =
    Json.obj(
      "id"    -> Json.fromInt(user.id.value),
      "email" -> user.email.asJson,
      "name"  -> s"${user.firstName} ${user.lastName}".trim.asJson,
    )

  private def scopeJson(
      user: AuthenticatedUser,
      orgId: OrgId,
      orgName: Option[String],
      projectId: ProjectId,
      projectName: Option[String],
      environmentId: Option[EnvId],
      envName: Option[String],
  )(using EntityId[OrgId], EntityId[ProjectId], EntityId[EnvId]): Json = {
    val base = List(
      "actor"   -> actorJson(user),
      "org"     -> namedEntityJson(orgId, orgName),
      "project" -> namedEntityJson(projectId, projectName),
    )
    val env = environmentId.map(eid => "environment" -> namedEntityJson(eid, envName))
    Json.obj((base ++ env.toList)*)
  }

  def enqueueFlagEvent(
      outboxRepo: EventOutboxRepo[ConnectionIO],
      orgId: OrgId,
      projectId: ProjectId,
      flagId: FeatureFlagId,
      environmentId: Option[EnvId],
      user: AuthenticatedUser,
      eventType: EventType,
      eventId: String,
      occurredAt: java.time.Instant,
      orgName: Option[String],
      projectName: Option[String],
      envName: Option[String] = None,
      payload: Json,
  )(using EntityId[OrgId], EntityId[ProjectId], EntityId[EnvId]): ConnectionIO[Unit] =
    enqueueEvent(
      outboxRepo = outboxRepo,
      orgId = orgId,
      projectId = projectId,
      environmentId = environmentId,
      user = user,
      eventType = eventType,
      eventId = eventId,
      occurredAt = occurredAt,
      resourceType = "flag",
      resourceId = flagId.value,
      orgName = orgName,
      projectName = projectName,
      envName = envName,
      payload = payload,
    )

  def enqueueEvent(
      outboxRepo: EventOutboxRepo[ConnectionIO],
      orgId: OrgId,
      projectId: ProjectId,
      environmentId: Option[EnvId],
      user: AuthenticatedUser,
      eventType: EventType,
      eventId: String,
      occurredAt: java.time.Instant,
      resourceType: String,
      resourceId: Int,
      orgName: Option[String],
      projectName: Option[String],
      envName: Option[String] = None,
      payload: Json,
  )(using EntityId[OrgId], EntityId[ProjectId], EntityId[EnvId]): ConnectionIO[Unit] = {
    val scope       = scopeJson(user, orgId, orgName, projectId, projectName, environmentId, envName)
    val fullPayload = payload.deepMerge(Json.obj("scope" -> scope))
    outboxRepo
      .enqueue(
        OutboxEventWrite(
          eventId = eventId,
          orgId = orgId,
          projectId = projectId,
          environmentId = environmentId,
          eventType = eventType,
          eventVersion = 1,
          occurredAt = occurredAt,
          actorType = Some("user"),
          actorId = Some(user.id.value),
          resourceType = Some(resourceType),
          resourceId = Some(resourceId),
          traceId = None,
          payloadJson = fullPayload.noSpaces,
          payloadSchemaVersion = 1,
        )
      )
      .void
  }
}
