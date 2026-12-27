package yipada.admin.events

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import cats.syntax.all.*
import cats.~>
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import yipada.admin.DbSupport
import yipada.admin.db.*
import yipada.core.model.{EnvId, OrgId, ProjectId}
import yipada.test.TestSupport

import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class EventFanoutWorkerTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with TestSupport with DbSupport {

  given Logger[IO] = NoOpLogger[IO]

  private def baseEvent(id: Long = 1L): OutboxEvent = OutboxEvent(
    id = id,
    eventId = "evt-1",
    orgId = orgId(1),
    projectId = projectId(1),
    environmentId = None,
    eventType = EventTypes.FlagCreated,
    eventVersion = 1,
    occurredAt = Instant.parse("2026-02-20T00:00:00Z"),
    emittedAt = Instant.parse("2026-02-20T00:00:00Z"),
    actorType = Some("user"),
    actorId = Some(1),
    resourceType = Some("flag"),
    resourceId = Some(1),
    traceId = None,
    payloadJson = """{"key":"flag"}""",
    payloadSchemaVersion = 1,
    status = EventOutboxStatus.FanoutInProgress,
    fanoutAttempts = 1,
    nextAttemptAt = None,
    lastError = None,
  )

  private def destination(id: Int): EventDestination = EventDestination(
    id = id,
    orgId = orgId(1),
    projectId = projectId(1),
    environmentId = None,
    destinationType = DestinationType.WebhookHttp,
    name = "test",
    configJson = """{"url":"https://example.test"}""",
    enabled = true,
    secretCurrent = "secret",
    secretPrevious = None,
    timeoutMs = 5000,
    maxAttempts = Some(10),
  )

  private class RecordingOutboxRepo(events: List[OutboxEvent]) extends EventOutboxRepo[ConnectionIO] {
    var fannedOutIds: List[Long]                                      = Nil
    var failedCalls: List[(Long, String, Instant)]                    = Nil
    override def enqueue(event: OutboxEventWrite): ConnectionIO[Long] =
      throw new UnsupportedOperationException
    override def claimPendingFanout(limit: Int): ConnectionIO[List[OutboxEvent]] =
      events.pure[ConnectionIO]
    override def markFannedOut(id: Long): ConnectionIO[Unit] = {
      fannedOutIds = fannedOutIds :+ id
      ().pure[ConnectionIO]
    }
    override def markFanoutFailed(id: Long, error: String, nextAttemptAt: Instant): ConnectionIO[Unit] = {
      failedCalls = failedCalls :+ (id, error, nextAttemptAt)
      ().pure[ConnectionIO]
    }
  }

  private class RecordingDestinationRepo(destinations: List[EventDestination])
      extends EventDestinationRepo[ConnectionIO] {
    override def listSubscribed(
        orgId: OrgId,
        projectId: ProjectId,
        environmentId: Option[EnvId],
        eventType: EventType,
    ): ConnectionIO[List[EventDestination]] = destinations.pure[ConnectionIO]

    override def listProjectWebhooks(orgId: OrgId, projectId: ProjectId) = throw new UnsupportedOperationException
    override def getProjectWebhook(orgId: OrgId, projectId: ProjectId, destinationId: Int) =
      throw new UnsupportedOperationException
    override def createProjectWebhook(orgId: OrgId, write: ProjectWebhookWrite) =
      throw new UnsupportedOperationException
    override def updateProjectWebhook(
        orgId: OrgId,
        projectId: ProjectId,
        destinationId: Int,
        write: ProjectWebhookWrite,
    ) =
      throw new UnsupportedOperationException
    override def rotateProjectWebhookSecret(
        orgId: OrgId,
        projectId: ProjectId,
        destinationId: Int,
        newSecret: String,
        leewayHours: Int,
    ) =
      throw new UnsupportedOperationException
    override def completeProjectWebhookSecretRotation(orgId: OrgId, projectId: ProjectId, destinationId: Int) =
      throw new UnsupportedOperationException
    override def abortProjectWebhookSecretRotation(orgId: OrgId, projectId: ProjectId, destinationId: Int) =
      throw new UnsupportedOperationException
    override def deleteProjectWebhook(orgId: OrgId, projectId: ProjectId, destinationId: Int) =
      throw new UnsupportedOperationException
    override def listSlackDestinations(orgId: OrgId, projectId: ProjectId) =
      throw new UnsupportedOperationException
    override def getSlackDestination(orgId: OrgId, projectId: ProjectId, destinationId: Int) =
      throw new UnsupportedOperationException
    override def createSlackDestination(orgId: OrgId, write: yipada.admin.db.SlackDestinationWrite) =
      throw new UnsupportedOperationException
    override def updateSlackDestination(
        orgId: OrgId,
        projectId: ProjectId,
        destinationId: Int,
        update: yipada.admin.db.SlackDestinationUpdate,
    ) =
      throw new UnsupportedOperationException
    override def deleteSlackDestination(orgId: OrgId, projectId: ProjectId, destinationId: Int) =
      throw new UnsupportedOperationException
    override def countIntegrationsByOrg(orgId: OrgId) =
      throw new UnsupportedOperationException
  }

  /** A transact that fails on a specific call (1-indexed). All other calls use testTransact. */
  private def failingTransact(failOnCall: Int, error: Throwable): ConnectionIO ~> IO = {
    val counter = new AtomicInteger(0)
    new (ConnectionIO ~> IO) {
      override def apply[A](fa: ConnectionIO[A]): IO[A] =
        if (counter.incrementAndGet() == failOnCall) IO.raiseError(error)
        else testTransact(fa)
    }
  }

  private class RecordingDeliveryRepo extends EventDeliveryRepo[ConnectionIO] {
    var enqueuedDeliveries: List[List[EventDeliveryWrite]]                                  = Nil
    override def enqueueDeliveries(deliveries: List[EventDeliveryWrite]): ConnectionIO[Int] = {
      enqueuedDeliveries = enqueuedDeliveries :+ deliveries
      deliveries.size.pure[ConnectionIO]
    }
    override def claimDueDeliveries(limit: Int, workerId: String, leaseSeconds: Int) =
      throw new UnsupportedOperationException
    override def markSucceeded(id: Long, statusCode: Int) = throw new UnsupportedOperationException
    override def scheduleRetry(id: Long, nextAttemptAt: Instant, statusCode: Option[Int], error: String) =
      throw new UnsupportedOperationException
    override def markPermanentFailure(id: Long, statusCode: Option[Int], error: String) =
      throw new UnsupportedOperationException
    override def markDeadLetter(id: Long, statusCode: Option[Int], error: String) =
      throw new UnsupportedOperationException
    override def markSkipped(id: Long, reason: String)     = throw new UnsupportedOperationException
    override def addAttempt(attempt: DeliveryAttemptWrite) = throw new UnsupportedOperationException
    override def autoDisableDestinationIfNeeded(
        destinationId: Int,
        terminalStatusCode: Option[Int],
        isPermanentFailure: Boolean,
    ) =
      throw new UnsupportedOperationException
    override def listDeliveriesForDestination(destinationId: Int, limit: Int, offset: Int) =
      throw new UnsupportedOperationException
    override def listAttemptsForDelivery(deliveryId: Long, destinationId: Int) =
      throw new UnsupportedOperationException
  }

  "EventFanoutWorker" should "fan out event to multiple destinations" in {
    val event        = baseEvent()
    val dest1        = destination(1)
    val dest2        = destination(2)
    val outboxRepo   = new RecordingOutboxRepo(List(event))
    val destRepo     = new RecordingDestinationRepo(List(dest1, dest2))
    val deliveryRepo = new RecordingDeliveryRepo

    val worker = new EventFanoutWorker[IO](outboxRepo, destRepo, deliveryRepo, testTransact)

    worker.runOnce().map { processed =>
      processed shouldBe 1
      outboxRepo.fannedOutIds shouldBe List(1L)
      deliveryRepo.enqueuedDeliveries should have size 1
      deliveryRepo.enqueuedDeliveries.head should have size 2
      deliveryRepo.enqueuedDeliveries.head.map(_.destinationId) should contain theSameElementsAs List(1, 2)
    }
  }

  it should "mark event fanned out when no destinations match" in {
    val event        = baseEvent()
    val outboxRepo   = new RecordingOutboxRepo(List(event))
    val destRepo     = new RecordingDestinationRepo(Nil)
    val deliveryRepo = new RecordingDeliveryRepo

    val worker = new EventFanoutWorker[IO](outboxRepo, destRepo, deliveryRepo, testTransact)

    worker.runOnce().map { processed =>
      processed shouldBe 1
      outboxRepo.fannedOutIds shouldBe List(1L)
      deliveryRepo.enqueuedDeliveries shouldBe empty
    }
  }

  it should "return 0 when no events are pending" in {
    val outboxRepo   = new RecordingOutboxRepo(Nil)
    val destRepo     = new RecordingDestinationRepo(Nil)
    val deliveryRepo = new RecordingDeliveryRepo

    val worker = new EventFanoutWorker[IO](outboxRepo, destRepo, deliveryRepo, testTransact)

    worker.runOnce().map { processed =>
      processed shouldBe 0
      outboxRepo.fannedOutIds shouldBe empty
      deliveryRepo.enqueuedDeliveries shouldBe empty
    }
  }

  it should "mark event failed on error and continue" in {
    val event        = baseEvent()
    val outboxRepo   = new RecordingOutboxRepo(List(event))
    val destRepo     = new RecordingDestinationRepo(Nil)
    val deliveryRepo = new RecordingDeliveryRepo
    // Call sequence: 1=claimPendingFanout, 2=listSubscribed (fail here), 3=markFanoutFailed
    val transact = failingTransact(failOnCall = 2, new RuntimeException("db error"))

    val worker = new EventFanoutWorker[IO](outboxRepo, destRepo, deliveryRepo, transact)

    worker.runOnce().map { processed =>
      processed shouldBe 0
      outboxRepo.failedCalls should have size 1
      outboxRepo.failedCalls.head._1 shouldBe 1L
      outboxRepo.failedCalls.head._2 shouldBe "db error"
    }
  }
}
