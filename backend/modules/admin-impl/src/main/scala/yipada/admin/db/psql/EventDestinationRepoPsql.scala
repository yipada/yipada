package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.{ConnectionIO, Update}
import yipada.admin.db.{
  EventDestination,
  EventDestinationRepo,
  ProjectWebhook,
  ProjectWebhookWrite,
  SlackDestination,
  SlackDestinationUpdate,
  SlackDestinationWrite,
}
import yipada.admin.events.EventType
import yipada.core.EncryptionService
import yipada.core.db.RepositoryError
import yipada.core.model.{EnvId, OrgId, ProjectId}

import java.time.Instant

class EventDestinationRepoPsql(enc: EncryptionService, clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends EventDestinationRepo[ConnectionIO]
    with DoobieOps {

  private case class ProjectWebhookRow(
      id: Int,
      orgId: OrgId,
      projectId: ProjectId,
      environmentId: Option[EnvId],
      name: String,
      configJson: String,
      enabled: Boolean,
      secretCurrent: String,
      secretPrevious: Option[String],
      oldSecretValidUntil: Option[Instant],
      disabledBySystem: Boolean,
      disabledReason: Option[String],
      disabledAt: Option[Instant],
      timeoutMs: Int,
      maxAttempts: Option[Int],
      createdAt: Instant,
      updatedAt: Instant,
  )

  private def decryptDestination(d: EventDestination): EventDestination =
    d.copy(
      secretCurrent = enc.decrypt(d.secretCurrent),
      secretPrevious = d.secretPrevious.map(enc.decrypt),
      configJson = enc.decrypt(d.configJson),
    )

  override def listSubscribed(
      orgId: OrgId,
      projectId: ProjectId,
      environmentId: Option[EnvId],
      eventType: EventType,
  ): ConnectionIO[List[EventDestination]] =
    sql"""
      select
        d.id,
        d.org_id,
        d.project_id,
        d.environment_id,
        d.destination_type,
        d.name,
        d.config_encrypted,
        d.enabled,
        d.secret_current_encrypted,
        d.secret_previous_encrypted,
        d.timeout_ms,
        d.max_attempts
      from event_destinations d
      join event_destination_subscriptions s
        on s.destination_id = d.id
      where d.org_id = $orgId
        and d.project_id = $projectId
        and d.enabled = true
        and s.event_type = $eventType
        and (
          $environmentId is null
          or d.environment_id is null
          or d.environment_id = $environmentId
        )
      order by d.id asc
    """.query[EventDestination].to[List].map(_.map(decryptDestination))

  override def listProjectWebhooks(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[ProjectWebhook]] =
    sql"""
      select
        d.id,
        d.org_id,
        d.project_id,
        d.environment_id,
        d.name,
        d.config_encrypted,
        d.enabled,
        d.secret_current_encrypted,
        d.secret_previous_encrypted,
        d.old_secret_valid_until,
        d.disabled_by_system,
        d.disabled_reason,
        d.disabled_at,
        d.timeout_ms,
        d.max_attempts,
        d.created_at,
        d.updated_at
      from event_destinations d
      where d.org_id = $orgId
        and d.project_id = $projectId
        and d.destination_type = 'webhook_http'
      order by d.id asc
    """.query[ProjectWebhookRow].to[List].flatMap { rows =>
      if rows.isEmpty then List.empty[ProjectWebhook].pure[ConnectionIO]
      else
        listEventTypesForIds(rows.map(_.id)).map { eventTypesMap =>
          rows.map(row => toProjectWebhookPure(decryptWebhookRow(row), eventTypesMap.getOrElse(row.id, Nil)))
        }
    }

  override def getProjectWebhook(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
  ): ConnectionIO[Option[ProjectWebhook]] =
    sql"""
      select
        d.id,
        d.org_id,
        d.project_id,
        d.environment_id,
        d.name,
        d.config_encrypted,
        d.enabled,
        d.secret_current_encrypted,
        d.secret_previous_encrypted,
        d.old_secret_valid_until,
        d.disabled_by_system,
        d.disabled_reason,
        d.disabled_at,
        d.timeout_ms,
        d.max_attempts,
        d.created_at,
        d.updated_at
      from event_destinations d
      where d.id = $destinationId
        and d.org_id = $orgId
        and d.project_id = $projectId
        and d.destination_type = 'webhook_http'
    """.query[ProjectWebhookRow].option.flatMap {
      case Some(row) => toProjectWebhook(decryptWebhookRow(row)).map(Some(_))
      case None      => none[ProjectWebhook].pure[ConnectionIO]
    }

  override def createProjectWebhook(
      orgId: OrgId,
      write: ProjectWebhookWrite,
  ): ConnectionIO[Either[RepositoryError, Int]] =
    clock.realTimeInstant.flatMap { now =>
      val encSecret = enc.encrypt(write.secretCurrent)
      val encConfig = enc.encrypt(write.configJson)
      sql"""
        insert into event_destinations (
          org_id,
          project_id,
          environment_id,
          destination_type,
          name,
          config_encrypted,
          enabled,
          secret_current_encrypted,
          timeout_ms,
          max_attempts,
          created_by,
          created_at,
          updated_at
        )
        values (
          $orgId,
          ${write.projectId},
          ${write.environmentId},
          'webhook_http',
          ${write.name},
          $encConfig,
          ${write.enabled},
          $encSecret,
          ${write.timeoutMs},
          ${write.maxAttempts},
          ${write.createdBy},
          $now,
          $now
        )
      """.update.withUniqueGeneratedKeys[Int]("id").attemptSql.flatMap {
        case Left(err) =>
          Left(RepositoryError.fromSqlException(err)).pure[ConnectionIO]
        case Right(destinationId) =>
          setEventTypes(destinationId, write.eventTypes).attemptSql.map {
            case Left(err) => Left(RepositoryError.fromSqlException(err))
            case Right(_)  => Right(destinationId)
          }
      }
    }

  override def updateProjectWebhook(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
      write: ProjectWebhookWrite,
  ): ConnectionIO[Either[RepositoryError, Boolean]] =
    clock.realTimeInstant.flatMap { now =>
      val encSecret = enc.encrypt(write.secretCurrent)
      val encConfig = enc.encrypt(write.configJson)
      sql"""
        update event_destinations
        set name = ${write.name},
            environment_id = ${write.environmentId},
            config_encrypted = $encConfig,
            enabled = ${write.enabled},
            disabled_by_system = case when ${write.enabled} then false else disabled_by_system end,
            disabled_reason = case when ${write.enabled} then null else disabled_reason end,
            disabled_at = case when ${write.enabled} then null else disabled_at end,
            secret_current_encrypted = $encSecret,
            timeout_ms = ${write.timeoutMs},
            max_attempts = ${write.maxAttempts},
            updated_at = $now
        where id = $destinationId
          and org_id = $orgId
          and project_id = $projectId
          and destination_type = 'webhook_http'
      """.update.run.attemptSql.flatMap {
        case Left(err) =>
          Left(RepositoryError.fromSqlException(err)).pure[ConnectionIO]
        case Right(0) =>
          Right(false).pure[ConnectionIO]
        case Right(_) =>
          setEventTypes(destinationId, write.eventTypes).attemptSql.map {
            case Left(err) => Left(RepositoryError.fromSqlException(err))
            case Right(_)  => Right(true)
          }
      }
    }

  override def deleteProjectWebhook(orgId: OrgId, projectId: ProjectId, destinationId: Int): ConnectionIO[Boolean] =
    sql"""
      delete from event_destinations
      where id = $destinationId
        and org_id = $orgId
        and project_id = $projectId
        and destination_type = 'webhook_http'
    """.update.run.map(_ > 0)

  override def rotateProjectWebhookSecret(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
      newSecret: String,
      leewayHours: Int,
  ): ConnectionIO[Either[RepositoryError, Boolean]] =
    clock.realTimeInstant.flatMap { now =>
      val encNewSecret = enc.encrypt(newSecret)
      sql"""
        update event_destinations
        set secret_previous_encrypted = secret_current_encrypted,
            secret_current_encrypted = $encNewSecret,
            old_secret_valid_until = $now + ($leewayHours * interval '1 hour'),
            updated_at = $now
        where id = $destinationId
          and org_id = $orgId
          and project_id = $projectId
          and destination_type = 'webhook_http'
      """.update.run.attemptSql.map {
        case Left(err) =>
          Left(RepositoryError.fromSqlException(err))
        case Right(updated) =>
          Right(updated > 0)
      }
    }

  override def completeProjectWebhookSecretRotation(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
  ): ConnectionIO[Either[RepositoryError, Boolean]] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        update event_destinations
        set secret_previous_encrypted = null,
            old_secret_valid_until = null,
            updated_at = $now
        where id = $destinationId
          and org_id = $orgId
          and project_id = $projectId
          and destination_type = 'webhook_http'
          and secret_previous_encrypted is not null
      """.update.run.attemptSql.map {
        case Left(err) =>
          Left(RepositoryError.fromSqlException(err))
        case Right(updated) =>
          Right(updated > 0)
      }
    }

  override def abortProjectWebhookSecretRotation(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
  ): ConnectionIO[Either[RepositoryError, Boolean]] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        update event_destinations
        set secret_current_encrypted = secret_previous_encrypted,
            secret_previous_encrypted = null,
            old_secret_valid_until = null,
            updated_at = $now
        where id = $destinationId
          and org_id = $orgId
          and project_id = $projectId
          and destination_type = 'webhook_http'
          and secret_previous_encrypted is not null
      """.update.run.attemptSql.map {
        case Left(err) =>
          Left(RepositoryError.fromSqlException(err))
        case Right(updated) =>
          Right(updated > 0)
      }
    }

  private def setEventTypes(destinationId: Int, eventTypes: List[EventType]): ConnectionIO[Unit] = {
    val normalizedTypes = eventTypes.distinct.sortBy(_.dbKey)
    for {
      _ <- sql"delete from event_destination_subscriptions where destination_id = $destinationId".update.run
      _ <-
        if normalizedTypes.isEmpty then 0.pure[ConnectionIO]
        else
          Update[(Int, EventType)](
            """
                 insert into event_destination_subscriptions (destination_id, event_type)
                 values (?, ?)
               """
          ).updateMany(normalizedTypes.map(t => (destinationId, t)))
    } yield ()
  }

  private def listEventTypes(destinationId: Int): ConnectionIO[List[EventType]] =
    sql"""
      select event_type
      from event_destination_subscriptions
      where destination_id = $destinationId
      order by event_type asc
    """.query[EventType].to[List]

  private def listEventTypesForIds(ids: List[Int]): ConnectionIO[Map[Int, List[EventType]]] = {
    import org.typelevel.doobie.Fragments
    ids.toNel match {
      case None      => Map.empty[Int, List[EventType]].pure[ConnectionIO]
      case Some(nel) =>
        val inClause = Fragments.in(fr"destination_id", nel)
        (fr"select destination_id, event_type from event_destination_subscriptions where" ++ inClause ++
          fr"order by destination_id, event_type asc")
          .query[(Int, EventType)]
          .to[List]
          .map(_.groupMap(_._1)(_._2))
    }
  }

  private def decryptWebhookRow(row: ProjectWebhookRow): ProjectWebhookRow =
    row.copy(
      secretCurrent = enc.decrypt(row.secretCurrent),
      secretPrevious = row.secretPrevious.map(enc.decrypt),
      configJson = enc.decrypt(row.configJson),
    )

  private def toProjectWebhook(row: ProjectWebhookRow): ConnectionIO[ProjectWebhook] =
    listEventTypes(row.id).map(eventTypes => toProjectWebhookPure(row, eventTypes))

  private def toProjectWebhookPure(row: ProjectWebhookRow, eventTypes: List[EventType]): ProjectWebhook =
    ProjectWebhook(
      id = row.id,
      orgId = row.orgId,
      projectId = row.projectId,
      environmentId = row.environmentId,
      name = row.name,
      configJson = row.configJson,
      enabled = row.enabled,
      secretCurrent = row.secretCurrent,
      secretPrevious = row.secretPrevious,
      oldSecretValidUntil = row.oldSecretValidUntil,
      disabledBySystem = row.disabledBySystem,
      disabledReason = row.disabledReason,
      disabledAt = row.disabledAt,
      timeoutMs = row.timeoutMs,
      maxAttempts = row.maxAttempts,
      eventTypes = eventTypes,
      createdAt = row.createdAt,
      updatedAt = row.updatedAt,
    )

  // ---------------------------------------------------------------------------
  // Slack Incoming Webhook destinations
  // ---------------------------------------------------------------------------

  private case class SlackDestinationRow(
      id: Int,
      orgId: OrgId,
      projectId: ProjectId,
      environmentId: Option[EnvId],
      name: String,
      configJson: String,
      enabled: Boolean,
      disabledBySystem: Boolean,
      disabledReason: Option[String],
      disabledAt: Option[Instant],
      createdAt: Instant,
      updatedAt: Instant,
  )

  private def decryptSlackRow(row: SlackDestinationRow): SlackDestinationRow =
    row.copy(configJson = enc.decrypt(row.configJson))

  override def listSlackDestinations(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[SlackDestination]] =
    sql"""
      select
        d.id,
        d.org_id,
        d.project_id,
        d.environment_id,
        d.name,
        d.config_encrypted,
        d.enabled,
        d.disabled_by_system,
        d.disabled_reason,
        d.disabled_at,
        d.created_at,
        d.updated_at
      from event_destinations d
      where d.org_id = $orgId
        and d.project_id = $projectId
        and d.destination_type = 'slack_incoming_webhook'
      order by d.id asc
    """.query[SlackDestinationRow].to[List].flatMap { rows =>
      if rows.isEmpty then List.empty[SlackDestination].pure[ConnectionIO]
      else
        listEventTypesForIds(rows.map(_.id)).map { eventTypesMap =>
          rows.map(row => toSlackDestination(decryptSlackRow(row), eventTypesMap.getOrElse(row.id, Nil)))
        }
    }

  override def getSlackDestination(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
  ): ConnectionIO[Option[SlackDestination]] =
    sql"""
      select
        d.id,
        d.org_id,
        d.project_id,
        d.environment_id,
        d.name,
        d.config_encrypted,
        d.enabled,
        d.disabled_by_system,
        d.disabled_reason,
        d.disabled_at,
        d.created_at,
        d.updated_at
      from event_destinations d
      where d.id = $destinationId
        and d.org_id = $orgId
        and d.project_id = $projectId
        and d.destination_type = 'slack_incoming_webhook'
    """.query[SlackDestinationRow].option.flatMap {
      case Some(row) => listEventTypes(row.id).map(et => Some(toSlackDestination(decryptSlackRow(row), et)))
      case None      => none[SlackDestination].pure[ConnectionIO]
    }

  override def createSlackDestination(
      orgId: OrgId,
      write: SlackDestinationWrite,
  ): ConnectionIO[Either[RepositoryError, Int]] =
    clock.realTimeInstant.flatMap { now =>
      val configJson = encodeSlackConfig(write)
      val encConfig  = enc.encrypt(configJson)
      val encSecret  = enc.encrypt("unused")
      sql"""
        insert into event_destinations (
          org_id,
          project_id,
          environment_id,
          destination_type,
          name,
          config_encrypted,
          enabled,
          secret_current_encrypted,
          timeout_ms,
          max_attempts,
          created_by,
          created_at,
          updated_at
        )
        values (
          $orgId,
          ${write.projectId},
          ${write.environmentId},
          'slack_incoming_webhook',
          ${write.name},
          $encConfig,
          ${write.enabled},
          $encSecret,
          10000,
          5,
          ${write.createdBy},
          $now,
          $now
        )
      """.update.withUniqueGeneratedKeys[Int]("id").attemptSql.flatMap {
        case Left(err) =>
          Left(RepositoryError.fromSqlException(err)).pure[ConnectionIO]
        case Right(destinationId) =>
          setEventTypes(destinationId, write.eventTypes).attemptSql.map {
            case Left(err) => Left(RepositoryError.fromSqlException(err))
            case Right(_)  => Right(destinationId)
          }
      }
    }

  override def updateSlackDestination(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
      update: SlackDestinationUpdate,
  ): ConnectionIO[Either[RepositoryError, Boolean]] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        update event_destinations
        set name = ${update.name},
            environment_id = ${update.environmentId},
            enabled = ${update.enabled},
            disabled_by_system = case when ${update.enabled} then false else disabled_by_system end,
            disabled_reason = case when ${update.enabled} then null else disabled_reason end,
            disabled_at = case when ${update.enabled} then null else disabled_at end,
            updated_at = $now
        where id = $destinationId
          and org_id = $orgId
          and project_id = $projectId
          and destination_type = 'slack_incoming_webhook'
      """.update.run.attemptSql.flatMap {
        case Left(err) =>
          Left(RepositoryError.fromSqlException(err)).pure[ConnectionIO]
        case Right(0) =>
          Right(false).pure[ConnectionIO]
        case Right(_) =>
          setEventTypes(destinationId, update.eventTypes).attemptSql.map {
            case Left(err) => Left(RepositoryError.fromSqlException(err))
            case Right(_)  => Right(true)
          }
      }
    }

  override def deleteSlackDestination(orgId: OrgId, projectId: ProjectId, destinationId: Int): ConnectionIO[Boolean] =
    sql"""
      delete from event_destinations
      where id = $destinationId
        and org_id = $orgId
        and project_id = $projectId
        and destination_type = 'slack_incoming_webhook'
    """.update.run.map(_ > 0)

  private def encodeSlackConfig(write: SlackDestinationWrite): String = {
    import io.circe.Json
    Json
      .obj(
        "webhookUrl"  -> Json.fromString(write.webhookUrl),
        "teamId"      -> write.teamId.fold(Json.Null)(Json.fromString),
        "teamName"    -> write.teamName.fold(Json.Null)(Json.fromString),
        "channelId"   -> write.channelId.fold(Json.Null)(Json.fromString),
        "channelName" -> write.channelName.fold(Json.Null)(Json.fromString),
      )
      .noSpaces
  }

  private def parseSlackConfig(
      configJson: String
  ): (String, Option[String], Option[String], Option[String], Option[String]) = {
    val cursor      = io.circe.parser.parse(configJson).toOption.map(_.hcursor)
    val webhookUrl  = cursor.flatMap(_.get[String]("webhookUrl").toOption).getOrElse("")
    val teamId      = cursor.flatMap(_.get[String]("teamId").toOption)
    val teamName    = cursor.flatMap(_.get[String]("teamName").toOption)
    val channelId   = cursor.flatMap(_.get[String]("channelId").toOption)
    val channelName = cursor.flatMap(_.get[String]("channelName").toOption)
    (webhookUrl, teamId, teamName, channelId, channelName)
  }

  private def toSlackDestination(row: SlackDestinationRow, eventTypes: List[EventType]): SlackDestination = {
    val (webhookUrl, teamId, teamName, channelId, channelName) = parseSlackConfig(row.configJson)
    SlackDestination(
      id = row.id,
      orgId = row.orgId,
      projectId = row.projectId,
      environmentId = row.environmentId,
      name = row.name,
      webhookUrl = webhookUrl,
      enabled = row.enabled,
      disabledBySystem = row.disabledBySystem,
      disabledReason = row.disabledReason,
      disabledAt = row.disabledAt,
      eventTypes = eventTypes,
      createdAt = row.createdAt,
      updatedAt = row.updatedAt,
      teamId = teamId,
      teamName = teamName,
      channelId = channelId,
      channelName = channelName,
    )
  }

  override def countIntegrationsByOrg(orgId: OrgId): ConnectionIO[Int] =
    sql"""SELECT COUNT(*) FROM event_destinations
         |WHERE org_id = $orgId""".stripMargin
      .query[Int]
      .unique
}
