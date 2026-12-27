package yipada.admin.db.psql

import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.{EventOutboxRepo, EventOutboxStatus, OutboxEvent, OutboxEventWrite}

import java.time.Instant

class EventOutboxRepoPsql(
    defaultFanoutWorkerId: String = "event-fanout-worker",
    defaultFanoutLeaseSecs: Int = 60,
) extends EventOutboxRepo[ConnectionIO]
    with DoobieOps {

  override def enqueue(event: OutboxEventWrite): ConnectionIO[Long] =
    sql"""
      insert into event_outbox (
        event_id,
        org_id,
        project_id,
        environment_id,
        event_type,
        event_version,
        occurred_at,
        actor_type,
        actor_id,
        resource_type,
        resource_id,
        trace_id,
        payload,
        payload_schema_version,
        status
      )
      values (
        ${event.eventId},
        ${event.orgId},
        ${event.projectId},
        ${event.environmentId},
        ${event.eventType},
        ${event.eventVersion},
        ${event.occurredAt},
        ${event.actorType},
        ${event.actorId},
        ${event.resourceType},
        ${event.resourceId},
        ${event.traceId},
        ${event.payloadJson}::jsonb,
        ${event.payloadSchemaVersion},
        ${EventOutboxStatus.PendingFanout}
      )
    """.update.withUniqueGeneratedKeys[Long]("id")

  override def claimPendingFanout(limit: Int): ConnectionIO[List[OutboxEvent]] =
    sql"""
      with candidate as (
        select id
        from event_outbox
        where (
            (
              status in (${EventOutboxStatus.PendingFanout}, ${EventOutboxStatus.FanoutFailed})
              and (next_attempt_at is null or next_attempt_at <= now())
            ) or (
              status = ${EventOutboxStatus.FanoutInProgress}
              and (lease_expires_at is null or lease_expires_at <= now())
            )
          )
        order by emitted_at asc
        for update skip locked
        limit $limit
      ),
      claimed as (
        update event_outbox e
        set status = ${EventOutboxStatus.FanoutInProgress},
            fanout_attempts = e.fanout_attempts + 1,
            next_attempt_at = null,
            last_error = null,
            lease_owner = $defaultFanoutWorkerId,
            lease_expires_at = now() + ($defaultFanoutLeaseSecs * interval '1 second')
        from candidate c
        where e.id = c.id
        returning
          e.id,
          e.event_id,
          e.org_id,
          e.project_id,
          e.environment_id,
          e.event_type,
          e.event_version,
          e.occurred_at,
          e.emitted_at,
          e.actor_type,
          e.actor_id,
          e.resource_type,
          e.resource_id,
          e.trace_id,
          e.payload::text,
          e.payload_schema_version,
          e.status,
          e.fanout_attempts,
          e.next_attempt_at,
          e.last_error
      )
      select
        id,
        event_id,
        org_id,
        project_id,
        environment_id,
        event_type,
        event_version,
        occurred_at,
        emitted_at,
        actor_type,
        actor_id,
        resource_type,
        resource_id,
        trace_id,
        payload,
        payload_schema_version,
        status,
        fanout_attempts,
        next_attempt_at,
        last_error
      from claimed
      order by emitted_at asc
    """.query[OutboxEvent].to[List]

  override def markFannedOut(id: Long): ConnectionIO[Unit] =
    sql"""
      update event_outbox
      set status = ${EventOutboxStatus.FannedOut},
          lease_owner = null,
          lease_expires_at = null,
          next_attempt_at = null,
          last_error = null
      where id = $id
    """.update.run.void

  override def markFanoutFailed(id: Long, error: String, nextAttemptAt: Instant): ConnectionIO[Unit] =
    sql"""
      update event_outbox
      set status = ${EventOutboxStatus.FanoutFailed},
          lease_owner = null,
          lease_expires_at = null,
          next_attempt_at = $nextAttemptAt,
          last_error = $error
      where id = $id
    """.update.run.void
}
