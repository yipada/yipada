package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import yipada.admin.db.psql.DoobieOps.given
import yipada.admin.db.{
  DestinationType,
  EventDeliveryStatus,
  EventDeliveryWrite,
  EventOutboxStatus,
  OutboxEventWrite
}
import yipada.admin.events.EventTypes
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.raiseError
import org.typelevel.doobie.implicits.*

import java.util.UUID

class EventDeliveryPipelineRepoPsqlTest extends RepoTest {
  private val orgRepo         = OrganizationRepoPsql()
  private val projectRepo     = ProjectRepoPsql()
  private val envRepo         = EnvironmentRepoPsql()
  private val outboxRepo      = EventOutboxRepoPsql()
  private val destinationRepo = EventDestinationRepoPsql(testEncryptionService)
  private val deliveryRepo    = EventDeliveryRepoPsql(testEncryptionService)

  private def insertProject(orgId: yipada.core.model.OrgId): ConnectionIO[yipada.core.model.ProjectId] =
    projectRepo.insert(orgId, project1).flatMap {
      case Right(id) => id.pure[ConnectionIO]
      case Left(err) => raiseError(new RuntimeException(err.userMessage))
    }

  private def insertEnvironment(
      orgId: yipada.core.model.OrgId,
      projectId: yipada.core.model.ProjectId
  ): ConnectionIO[yipada.core.model.EnvId] =
    envRepo.insert(orgId, projectId, env1).flatMap {
      case Right(id) => id.pure[ConnectionIO]
      case Left(err) => raiseError(new RuntimeException(err.userMessage))
    }

  it should "enqueue and claim outbox events for fanout" in {
    val test = for {
      orgId     <- orgRepo.insert(org1).orError
      projectId <- insertProject(orgId)
      now       <- Clock[ConnectionIO].realTimeInstant
      eventId = UUID.randomUUID().toString
      _ <- outboxRepo.enqueue(
        OutboxEventWrite(
          eventId = eventId,
          orgId = orgId,
          projectId = projectId,
          environmentId = None,
          eventType = EventTypes.FlagCreated,
          eventVersion = 1,
          occurredAt = now,
          actorType = Some("user"),
          actorId = Some(1),
          resourceType = Some("flag"),
          resourceId = Some(123),
          traceId = None,
          payloadJson = """{"hello":"world"}""",
          payloadSchemaVersion = 1
        )
      )
      claimed <- outboxRepo.claimPendingFanout(10)
      _       <- outboxRepo.markFannedOut(claimed.head.id)
      status  <- sql"""select status from event_outbox where event_id = $eventId"""
        .query[String]
        .unique
    } yield (claimed, status)

    test.transact(transactor).asserting { case (claimed, status) =>
      claimed should have size 1
      claimed.head.eventType shouldBe EventTypes.FlagCreated
      claimed.head.payloadJson should include("hello")
      status shouldBe "fanned_out"
    }
  }

  it should "reclaim stale fanout in-progress outbox events" in {
    val test = for {
      orgId     <- orgRepo.insert(org1).orError
      projectId <- insertProject(orgId)
      now       <- Clock[ConnectionIO].realTimeInstant
      eventId = UUID.randomUUID().toString
      _ <- outboxRepo.enqueue(
        OutboxEventWrite(
          eventId = eventId,
          orgId = orgId,
          projectId = projectId,
          environmentId = None,
          eventType = EventTypes.FlagCreated,
          eventVersion = 1,
          occurredAt = now,
          actorType = Some("user"),
          actorId = Some(1),
          resourceType = Some("flag"),
          resourceId = Some(321),
          traceId = None,
          payloadJson = """{"hello":"stale"}""",
          payloadSchemaVersion = 1
        )
      )
      _ <- sql"""
        update event_outbox
        set status = 'fanout_in_progress',
            fanout_attempts = 1,
            lease_owner = 'stale-worker',
            lease_expires_at = now() - interval '1 second'
        where event_id = $eventId
      """.update.run
      claimed <- outboxRepo.claimPendingFanout(10)
      state   <- sql"""
        select status, fanout_attempts, lease_owner
        from event_outbox
        where event_id = $eventId
      """.query[(String, Int, Option[String])].unique
    } yield (eventId, claimed, state)

    test.transact(transactor).asserting { case (eventId, claimed, (status, fanoutAttempts, leaseOwner)) =>
      claimed should have size 1
      claimed.head.eventId shouldBe eventId
      claimed.head.status shouldBe EventOutboxStatus.FanoutInProgress
      claimed.head.fanoutAttempts shouldBe 2

      status shouldBe "fanout_in_progress"
      fanoutAttempts shouldBe 2
      leaseOwner shouldBe Some("event-fanout-worker")
    }
  }

  it should "create and claim deliveries for subscribed destinations" in {
    val test = for {
      orgId     <- orgRepo.insert(org1).orError
      projectId <- insertProject(orgId)
      now       <- Clock[ConnectionIO].realTimeInstant
      eventId = UUID.randomUUID().toString
      outboxId <- outboxRepo.enqueue(
        OutboxEventWrite(
          eventId = eventId,
          orgId = orgId,
          projectId = projectId,
          environmentId = None,
          eventType = EventTypes.FlagUpdated,
          eventVersion = 1,
          occurredAt = now,
          actorType = Some("user"),
          actorId = Some(1),
          resourceType = Some("flag"),
          resourceId = Some(456),
          traceId = None,
          payloadJson = """{"name":"updated"}""",
          payloadSchemaVersion = 1
        )
      )
      encConfig = testEncryptionService.encrypt("""{"url":"https://example.test/webhook"}""")
      encSecret = testEncryptionService.encrypt("secret")
      destinationId <- sql"""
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
          created_at,
          updated_at
        ) values (
          $orgId,
          $projectId,
          null,
          'webhook_http',
          'Webhook A',
          $encConfig,
          true,
          $encSecret,
          5000,
          now(),
          now()
        )
      """.update.withUniqueGeneratedKeys[Int]("id")
      _ <- sql"""
        insert into event_destination_subscriptions (destination_id, event_type)
        values ($destinationId, ${EventTypes.FlagUpdated})
      """.update.run
      destinations <- destinationRepo.listSubscribed(orgId, projectId, None, EventTypes.FlagUpdated)
      _            <- deliveryRepo.enqueueDeliveries(
        List(
          EventDeliveryWrite(
            deliveryId = UUID.randomUUID().toString,
            eventOutboxId = outboxId,
            eventId = eventId,
            destinationId = destinationId
          )
        )
      )
      claimed <- deliveryRepo.claimDueDeliveries(limit = 10, workerId = "it-worker", leaseSeconds = 30)
      _       <- deliveryRepo.markSucceeded(claimed.head.id, 200)
      status  <- sql"""select status from event_deliveries where id = ${claimed.head.id}"""
        .query[String]
        .unique
    } yield (destinations, claimed, status)

    test.transact(transactor).asserting { case (destinations, claimed, status) =>
      destinations should have size 1
      destinations.head.destinationType shouldBe DestinationType.WebhookHttp

      claimed should have size 1
      claimed.head.eventType shouldBe EventTypes.FlagUpdated.dbKey
      claimed.head.attemptCount shouldBe 1

      status shouldBe EventDeliveryStatus.Succeeded.dbKey
    }
  }

  it should "reclaim expired in-progress deliveries" in {
    val test = for {
      orgId     <- orgRepo.insert(org1).orError
      projectId <- insertProject(orgId)
      now       <- Clock[ConnectionIO].realTimeInstant
      eventId = UUID.randomUUID().toString
      outboxId <- outboxRepo.enqueue(
        OutboxEventWrite(
          eventId = eventId,
          orgId = orgId,
          projectId = projectId,
          environmentId = None,
          eventType = EventTypes.FlagUpdated,
          eventVersion = 1,
          occurredAt = now,
          actorType = Some("user"),
          actorId = Some(1),
          resourceType = Some("flag"),
          resourceId = Some(777),
          traceId = None,
          payloadJson = """{"name":"stale-lease"}""",
          payloadSchemaVersion = 1
        )
      )
      encConfig2 = testEncryptionService.encrypt("""{"url":"https://example.test/reclaim"}""")
      encSecret2 = testEncryptionService.encrypt("secret")
      destinationId <- sql"""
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
          created_at,
          updated_at
        ) values (
          $orgId,
          $projectId,
          null,
          'webhook_http',
          'Webhook Reclaim',
          $encConfig2,
          true,
          $encSecret2,
          5000,
          now(),
          now()
        )
      """.update.withUniqueGeneratedKeys[Int]("id")
      _ <- deliveryRepo.enqueueDeliveries(
        List(
          EventDeliveryWrite(
            deliveryId = UUID.randomUUID().toString,
            eventOutboxId = outboxId,
            eventId = eventId,
            destinationId = destinationId
          )
        )
      )
      _ <- sql"""
        update event_deliveries
        set status = ${EventDeliveryStatus.InProgress},
            lease_owner = 'stale-worker',
            lease_expires_at = now() - interval '1 second',
            attempt_count = 1,
            last_attempt_at = now() - interval '2 minutes',
            updated_at = now() - interval '2 minutes'
        where event_id = $eventId
          and destination_id = $destinationId
      """.update.run
      claimed <- deliveryRepo.claimDueDeliveries(limit = 10, workerId = "it-reclaimer", leaseSeconds = 30)
      state   <- sql"""
        select status, lease_owner, attempt_count
        from event_deliveries
        where event_id = $eventId
          and destination_id = $destinationId
      """.query[(String, Option[String], Int)].unique
    } yield (claimed, state)

    test.transact(transactor).asserting { case (claimed, (status, leaseOwner, attemptCount)) =>
      claimed should have size 1
      claimed.head.eventId should not be empty
      claimed.head.attemptCount shouldBe 2

      status shouldBe EventDeliveryStatus.InProgress.dbKey
      leaseOwner shouldBe Some("it-reclaimer")
      attemptCount shouldBe 2
    }
  }

  it should "treat environment filter as optional while always including project-level events" in {
    val test = for {
      orgId     <- orgRepo.insert(org1).orError
      projectId <- insertProject(orgId)
      envA      <- insertEnvironment(orgId, projectId)
      envB      <- envRepo.insert(orgId, projectId, env2).flatMap {
        case Right(id) => id.pure[ConnectionIO]
        case Left(err) => raiseError(new RuntimeException(err.userMessage))
      }

      encAll  = testEncryptionService.encrypt("""{"url":"https://example.test/all"}""")
      encSecA = testEncryptionService.encrypt("secret-a")
      encEnvA = testEncryptionService.encrypt("""{"url":"https://example.test/env-a"}""")
      encSecB = testEncryptionService.encrypt("secret-b")
      encEnvB = testEncryptionService.encrypt("""{"url":"https://example.test/env-b"}""")
      encSecC = testEncryptionService.encrypt("secret-c")
      destinationAll <- sql"""
        insert into event_destinations (
          org_id, project_id, environment_id, destination_type, name, config_encrypted, enabled, secret_current_encrypted, timeout_ms, created_at, updated_at
        ) values (
          $orgId, $projectId, null, 'webhook_http', 'Webhook All',
          $encAll, true, $encSecA, 5000, now(), now()
        )
      """.update.withUniqueGeneratedKeys[Int]("id")

      destinationEnvA <- sql"""
        insert into event_destinations (
          org_id, project_id, environment_id, destination_type, name, config_encrypted, enabled, secret_current_encrypted, timeout_ms, created_at, updated_at
        ) values (
          $orgId, $projectId, $envA, 'webhook_http', 'Webhook Env A',
          $encEnvA, true, $encSecB, 5000, now(), now()
        )
      """.update.withUniqueGeneratedKeys[Int]("id")

      destinationEnvB <- sql"""
        insert into event_destinations (
          org_id, project_id, environment_id, destination_type, name, config_encrypted, enabled, secret_current_encrypted, timeout_ms, created_at, updated_at
        ) values (
          $orgId, $projectId, $envB, 'webhook_http', 'Webhook Env B',
          $encEnvB, true, $encSecC, 5000, now(), now()
        )
      """.update.withUniqueGeneratedKeys[Int]("id")

      _ <- sql"""
        insert into event_destination_subscriptions (destination_id, event_type)
        values
          ($destinationAll, ${EventTypes.FlagUpdated}),
          ($destinationEnvA, ${EventTypes.FlagUpdated}),
          ($destinationEnvB, ${EventTypes.FlagUpdated})
      """.update.run

      projectEventDestinations <- destinationRepo.listSubscribed(orgId, projectId, None, EventTypes.FlagUpdated)
      envAEventDestinations    <- destinationRepo.listSubscribed(orgId, projectId, Some(envA), EventTypes.FlagUpdated)
      envBEventDestinations    <- destinationRepo.listSubscribed(orgId, projectId, Some(envB), EventTypes.FlagUpdated)
    } yield (
      projectEventDestinations.map(_.name).toSet,
      envAEventDestinations.map(_.name).toSet,
      envBEventDestinations.map(_.name).toSet
    )

    test.transact(transactor).asserting { case (projectNames, envANames, envBNames) =>
      projectNames shouldBe Set("Webhook All", "Webhook Env A", "Webhook Env B")
      envANames shouldBe Set("Webhook All", "Webhook Env A")
      envBNames shouldBe Set("Webhook All", "Webhook Env B")
    }
  }
}
