package yipada.admin.db

import yipada.core.model.OrgId

import java.time.Instant

enum EventDeliveryStatus(val dbKey: String) {
  case Pending         extends EventDeliveryStatus("pending")
  case InProgress      extends EventDeliveryStatus("in_progress")
  case RetryScheduled  extends EventDeliveryStatus("retry_scheduled")
  case Succeeded       extends EventDeliveryStatus("succeeded")
  case FailedPermanent extends EventDeliveryStatus("failed_permanent")
  case DeadLetter      extends EventDeliveryStatus("dead_letter")
  case Skipped         extends EventDeliveryStatus("skipped")
}

object EventDeliveryStatus {
  private val byDbKey: Map[String, EventDeliveryStatus] =
    EventDeliveryStatus.values.iterator.map(v => v.dbKey -> v).toMap

  def fromDbKey(value: String): Option[EventDeliveryStatus] = byDbKey.get(value)
}

enum DestinationType(val dbKey: String) {
  case WebhookHttp          extends DestinationType("webhook_http")
  case SlackIncomingWebhook extends DestinationType("slack_incoming_webhook")
}

object DestinationType {
  private val byDbKey: Map[String, DestinationType] =
    DestinationType.values.iterator.map(v => v.dbKey -> v).toMap

  def fromDbKey(value: String): Option[DestinationType] = byDbKey.get(value)
}

case class EventDeliveryWrite(
    deliveryId: String,
    eventOutboxId: Long,
    eventId: String,
    destinationId: Int,
)

case class DeliveryTask(
    id: Long,
    deliveryId: String,
    eventOutboxId: Long,
    eventId: String,
    orgId: OrgId,
    eventType: String,
    occurredAt: Instant,
    eventPayloadJson: String,
    eventVersion: Int,
    payloadSchemaVersion: Int,
    destinationId: Int,
    destinationType: DestinationType,
    destinationConfigJson: String,
    secretCurrent: String,
    secretPrevious: Option[String],
    oldSecretValidUntil: Option[Instant],
    timeoutMs: Int,
    maxAttempts: Int,
    attemptCount: Int,
)

case class DeliveryAttemptWrite(
    deliveryId: Long,
    attemptNo: Int,
    startedAt: Instant,
    finishedAt: Instant,
    durationMs: Int,
    requestHeadersJson: Option[String],
    requestBodySha256: Option[String],
    responseStatus: Option[Int],
    responseHeadersJson: Option[String],
    errorClass: Option[String],
    errorMessage: Option[String],
)

case class DeliveryLogEntry(
    id: Long,
    deliveryId: String,
    eventId: String,
    eventType: String,
    status: EventDeliveryStatus,
    attemptCount: Int,
    lastHttpStatus: Option[Int],
    lastError: Option[String],
    createdAt: Instant,
    updatedAt: Instant,
)

case class DeliveryAttemptEntry(
    id: Long,
    attemptNo: Int,
    startedAt: Instant,
    finishedAt: Option[Instant],
    durationMs: Option[Int],
    responseStatus: Option[Int],
    errorClass: Option[String],
    errorMessage: Option[String],
)

trait EventDeliveryRepo[F[_]] {
  def enqueueDeliveries(deliveries: List[EventDeliveryWrite]): F[Int]
  def claimDueDeliveries(limit: Int, workerId: String, leaseSeconds: Int): F[List[DeliveryTask]]
  def markSucceeded(id: Long, statusCode: Int): F[Unit]
  def scheduleRetry(id: Long, nextAttemptAt: Instant, statusCode: Option[Int], error: String): F[Unit]
  def markPermanentFailure(id: Long, statusCode: Option[Int], error: String): F[Unit]
  def markDeadLetter(id: Long, statusCode: Option[Int], error: String): F[Unit]
  def markSkipped(id: Long, reason: String): F[Unit]
  def addAttempt(attempt: DeliveryAttemptWrite): F[Unit]
  def autoDisableDestinationIfNeeded(
      destinationId: Int,
      terminalStatusCode: Option[Int],
      isPermanentFailure: Boolean,
  ): F[Option[String]]
  def listDeliveriesForDestination(
      destinationId: Int,
      limit: Int,
      offset: Int,
  ): F[(List[DeliveryLogEntry], Int)]
  def listAttemptsForDelivery(deliveryId: Long, destinationId: Int): F[List[DeliveryAttemptEntry]]
}
