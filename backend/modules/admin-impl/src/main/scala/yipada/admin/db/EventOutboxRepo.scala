package yipada.admin.db

import yipada.admin.events.EventType
import yipada.core.model.{EnvId, OrgId, ProjectId}

import java.time.Instant

enum EventOutboxStatus(val dbKey: String) {
  case PendingFanout    extends EventOutboxStatus("pending_fanout")
  case FanoutInProgress extends EventOutboxStatus("fanout_in_progress")
  case FannedOut        extends EventOutboxStatus("fanned_out")
  case FanoutFailed     extends EventOutboxStatus("fanout_failed")
}

object EventOutboxStatus {
  private val byDbKey: Map[String, EventOutboxStatus] =
    EventOutboxStatus.values.iterator.map(v => v.dbKey -> v).toMap

  def fromDbKey(value: String): Option[EventOutboxStatus] = byDbKey.get(value)
}

case class OutboxEventWrite(
    eventId: String,
    orgId: OrgId,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    eventType: EventType,
    eventVersion: Int,
    occurredAt: Instant,
    actorType: Option[String],
    actorId: Option[Int],
    resourceType: Option[String],
    resourceId: Option[Int],
    traceId: Option[String],
    payloadJson: String,
    payloadSchemaVersion: Int,
)

case class OutboxEvent(
    id: Long,
    eventId: String,
    orgId: OrgId,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    eventType: EventType,
    eventVersion: Int,
    occurredAt: Instant,
    emittedAt: Instant,
    actorType: Option[String],
    actorId: Option[Int],
    resourceType: Option[String],
    resourceId: Option[Int],
    traceId: Option[String],
    payloadJson: String,
    payloadSchemaVersion: Int,
    status: EventOutboxStatus,
    fanoutAttempts: Int,
    nextAttemptAt: Option[Instant],
    lastError: Option[String],
)

trait EventOutboxRepo[F[_]] {
  def enqueue(event: OutboxEventWrite): F[Long]
  def claimPendingFanout(limit: Int): F[List[OutboxEvent]]
  def markFannedOut(id: Long): F[Unit]
  def markFanoutFailed(id: Long, error: String, nextAttemptAt: Instant): F[Unit]
}
