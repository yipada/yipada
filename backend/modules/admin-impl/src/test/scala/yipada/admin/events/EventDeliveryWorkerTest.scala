package yipada.admin.events

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import cats.syntax.all.*
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import yipada.admin.DbSupport
import yipada.admin.db.{
  DeliveryAttemptEntry,
  DeliveryAttemptWrite,
  DeliveryLogEntry,
  DeliveryTask,
  DestinationType,
  EventDeliveryRepo,
  EventDeliveryWrite,
}
import yipada.test.TestSupport

import java.time.Instant

class EventDeliveryWorkerTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with TestSupport with DbSupport {

  given Logger[IO] = NoOpLogger[IO]

  private def baseTask(attemptCount: Int = 1, maxAttempts: Int = 10): DeliveryTask =
    DeliveryTask(
      id = 1L,
      deliveryId = "delivery-1",
      eventOutboxId = 1L,
      eventId = "event-1",
      orgId = orgId(1),
      eventType = EventTypes.FlagUpdated.dbKey,
      occurredAt = Instant.parse("2026-02-20T00:00:00Z"),
      eventPayloadJson = """{"key":"flag"}""",
      eventVersion = 1,
      payloadSchemaVersion = 1,
      destinationId = 99,
      destinationType = DestinationType.WebhookHttp,
      destinationConfigJson = """{"url":"https://example.test/webhook"}""",
      secretCurrent = "secret",
      secretPrevious = None,
      oldSecretValidUntil = None,
      timeoutMs = 5000,
      maxAttempts = maxAttempts,
      attemptCount = attemptCount,
    )

  private final class RecordingDeliveryRepo(task: DeliveryTask, autoDisableResult: Option[String])
      extends EventDeliveryRepo[ConnectionIO] {
    var markedDeadLetter: Boolean                           = false
    var markedPermanentFailure: Boolean                     = false
    var autoDisableCalls: List[(Int, Option[Int], Boolean)] = Nil

    override def enqueueDeliveries(deliveries: List[EventDeliveryWrite]): ConnectionIO[Int] = 0.pure[ConnectionIO]

    override def claimDueDeliveries(limit: Int, workerId: String, leaseSeconds: Int): ConnectionIO[List[DeliveryTask]] =
      List(task).pure[ConnectionIO]

    override def markSucceeded(id: Long, statusCode: Int): ConnectionIO[Unit] = ().pure[ConnectionIO]

    override def scheduleRetry(
        id: Long,
        nextAttemptAt: Instant,
        statusCode: Option[Int],
        error: String,
    ): ConnectionIO[Unit] =
      ().pure[ConnectionIO]

    override def markPermanentFailure(id: Long, statusCode: Option[Int], error: String): ConnectionIO[Unit] = {
      markedPermanentFailure = true
      ().pure[ConnectionIO]
    }

    override def markDeadLetter(id: Long, statusCode: Option[Int], error: String): ConnectionIO[Unit] = {
      markedDeadLetter = true
      ().pure[ConnectionIO]
    }

    override def markSkipped(id: Long, reason: String): ConnectionIO[Unit] = ().pure[ConnectionIO]

    override def addAttempt(attempt: DeliveryAttemptWrite): ConnectionIO[Unit] = ().pure[ConnectionIO]

    override def autoDisableDestinationIfNeeded(
        destinationId: Int,
        terminalStatusCode: Option[Int],
        isPermanentFailure: Boolean,
    ): ConnectionIO[Option[String]] = {
      autoDisableCalls = autoDisableCalls :+ (destinationId, terminalStatusCode, isPermanentFailure)
      autoDisableResult.pure[ConnectionIO]
    }

    override def listDeliveriesForDestination(
        destinationId: Int,
        limit: Int,
        offset: Int,
    ): ConnectionIO[(List[DeliveryLogEntry], Int)] = (List.empty, 0).pure[ConnectionIO]

    override def listAttemptsForDelivery(
        deliveryId: Long,
        destinationId: Int,
    ): ConnectionIO[List[DeliveryAttemptEntry]] =
      List.empty.pure[ConnectionIO]
  }

  "EventDeliveryWorker" should "evaluate auto-disable after permanent failures" in {
    val task   = baseTask()
    val repo   = new RecordingDeliveryRepo(task, Some("auto_disabled.permanent_client_error"))
    val sender = new EventDeliverySender[IO] {
      override def send(task: DeliveryTask): IO[DeliveryResult] =
        IO.pure(DeliveryPermanentFailure(Some(401), "unauthorized"))
    }
    val worker = new EventDeliveryWorker[IO](repo, sender, testTransact)

    worker.runOnce().map { processed =>
      processed shouldBe 0
      repo.markedPermanentFailure shouldBe true
      repo.autoDisableCalls shouldBe List((99, Some(401), true))
    }
  }

  it should "handle exceptions with null getMessage gracefully" in {
    val task   = baseTask()
    val repo   = new RecordingDeliveryRepo(task, None)
    val sender = new EventDeliverySender[IO] {
      override def send(task: DeliveryTask): IO[DeliveryResult] =
        IO.raiseError(new RuntimeException(null: String))
    }
    val worker = new EventDeliveryWorker[IO](repo, sender, testTransact)

    worker.runOnce().map { processed =>
      processed shouldBe 0
    }
  }

  it should "evaluate auto-disable when retryable failures exhaust max attempts" in {
    val task   = baseTask(attemptCount = 3, maxAttempts = 3)
    val repo   = new RecordingDeliveryRepo(task, Some("auto_disabled.sustained_terminal_failures"))
    val sender = new EventDeliverySender[IO] {
      override def send(task: DeliveryTask): IO[DeliveryResult] =
        IO.pure(DeliveryRetryableFailure(Some(500), "upstream failed"))
    }
    val worker = new EventDeliveryWorker[IO](repo, sender, testTransact)

    worker.runOnce().map { processed =>
      processed shouldBe 0
      repo.markedDeadLetter shouldBe true
      repo.autoDisableCalls shouldBe List((99, Some(500), false))
    }
  }
}
