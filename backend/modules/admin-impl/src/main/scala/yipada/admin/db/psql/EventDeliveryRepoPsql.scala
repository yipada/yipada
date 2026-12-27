package yipada.admin.db.psql

import cats.syntax.all.*
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.{ConnectionIO, Update}
import yipada.admin.db.{
  DeliveryAttemptEntry,
  DeliveryAttemptWrite,
  DeliveryLogEntry,
  DeliveryTask,
  EventDeliveryRepo,
  EventDeliveryStatus,
  EventDeliveryWrite,
}
import yipada.core.EncryptionService

import java.time.Instant

class EventDeliveryRepoPsql(enc: EncryptionService) extends EventDeliveryRepo[ConnectionIO] with DoobieOps {

  private val defaultMaxAttempts = 10

  private def decryptTask(task: DeliveryTask): DeliveryTask =
    task.copy(
      destinationConfigJson = enc.decrypt(task.destinationConfigJson),
      secretCurrent = enc.decrypt(task.secretCurrent),
      secretPrevious = task.secretPrevious.map(enc.decrypt),
    )

  override def enqueueDeliveries(deliveries: List[EventDeliveryWrite]): ConnectionIO[Int] =
    if deliveries.isEmpty then 0.pure[ConnectionIO]
    else
      Update[(String, Long, String, Int)](
        """
          insert into event_deliveries (
            delivery_id,
            event_outbox_id,
            event_id,
            destination_id,
            status,
            attempt_count,
            next_attempt_at,
            created_at,
            updated_at
          )
          values (?, ?, ?, ?, 'pending', 0, now(), now(), now())
          on conflict (event_outbox_id, destination_id) do nothing
        """
      ).updateMany(deliveries.map(d => (d.deliveryId, d.eventOutboxId, d.eventId, d.destinationId)))

  override def claimDueDeliveries(limit: Int, workerId: String, leaseSeconds: Int): ConnectionIO[List[DeliveryTask]] =
    sql"""
      with candidate as (
        select d.id
        from event_deliveries d
        join event_destinations dest on dest.id = d.destination_id
        where (
            (
              d.status in (${EventDeliveryStatus.Pending}, ${EventDeliveryStatus.RetryScheduled})
              and d.next_attempt_at <= now()
            ) or (
              d.status = ${EventDeliveryStatus.InProgress}
              and (d.lease_expires_at is null or d.lease_expires_at <= now())
            )
          )
          and dest.enabled = true
        order by d.next_attempt_at asc, d.id asc
        for update skip locked
        limit $limit
      ),
      claimed as (
        update event_deliveries d
        set status = ${EventDeliveryStatus.InProgress},
            lease_owner = $workerId,
            lease_expires_at = now() + ($leaseSeconds * interval '1 second'),
            attempt_count = d.attempt_count + 1,
            last_attempt_at = now(),
            updated_at = now(),
            last_error = null
        from candidate c
        where d.id = c.id
        returning d.id, d.delivery_id, d.event_outbox_id, d.event_id, d.destination_id, d.attempt_count
      )
      select
        c.id,
        c.delivery_id,
        c.event_outbox_id,
        c.event_id,
        o.org_id,
        o.event_type,
        o.occurred_at,
        o.payload::text,
        o.event_version,
        o.payload_schema_version,
        dest.id,
        dest.destination_type,
        dest.config_encrypted,
        dest.secret_current_encrypted,
        dest.secret_previous_encrypted,
        dest.old_secret_valid_until,
        dest.timeout_ms,
        coalesce(dest.max_attempts, $defaultMaxAttempts),
        c.attempt_count
      from claimed c
      join event_outbox o on o.id = c.event_outbox_id
      join event_destinations dest on dest.id = c.destination_id
      order by c.id asc
    """.query[DeliveryTask].to[List].map(_.map(decryptTask))

  override def markSucceeded(id: Long, statusCode: Int): ConnectionIO[Unit] =
    sql"""
      with updated as (
        update event_deliveries
        set status = ${EventDeliveryStatus.Succeeded},
            lease_owner = null,
            lease_expires_at = null,
            last_http_status = $statusCode,
            last_error = null,
            updated_at = now()
        where id = $id
        returning destination_id
      )
      update event_destinations d
      set consecutive_failures = 0,
          consecutive_terminal_failures = 0,
          last_success_at = now(),
          updated_at = now()
      where d.id in (select destination_id from updated)
    """.update.run.void

  override def scheduleRetry(
      id: Long,
      nextAttemptAt: Instant,
      statusCode: Option[Int],
      error: String,
  ): ConnectionIO[Unit] =
    sql"""
      with updated as (
        update event_deliveries
        set status = ${EventDeliveryStatus.RetryScheduled},
            lease_owner = null,
            lease_expires_at = null,
            next_attempt_at = $nextAttemptAt,
            last_http_status = $statusCode,
            last_error = $error,
            updated_at = now()
        where id = $id
        returning destination_id
      )
      update event_destinations d
      set consecutive_failures = d.consecutive_failures + 1,
          last_failure_at = now(),
          updated_at = now()
      where d.id in (select destination_id from updated)
    """.update.run.void

  override def markPermanentFailure(id: Long, statusCode: Option[Int], error: String): ConnectionIO[Unit] =
    sql"""
      with updated as (
        update event_deliveries
        set status = ${EventDeliveryStatus.FailedPermanent},
            lease_owner = null,
            lease_expires_at = null,
            last_http_status = $statusCode,
            last_error = $error,
            updated_at = now()
        where id = $id
        returning destination_id
      )
      update event_destinations d
      set consecutive_failures = d.consecutive_failures + 1,
          consecutive_terminal_failures = d.consecutive_terminal_failures + 1,
          last_failure_at = now(),
          updated_at = now()
      where d.id in (select destination_id from updated)
    """.update.run.void

  override def markDeadLetter(id: Long, statusCode: Option[Int], error: String): ConnectionIO[Unit] =
    sql"""
      with updated as (
        update event_deliveries
        set status = ${EventDeliveryStatus.DeadLetter},
            lease_owner = null,
            lease_expires_at = null,
            last_http_status = $statusCode,
            last_error = $error,
            updated_at = now()
        where id = $id
        returning destination_id
      )
      update event_destinations d
      set consecutive_failures = d.consecutive_failures + 1,
          consecutive_terminal_failures = d.consecutive_terminal_failures + 1,
          last_failure_at = now(),
          updated_at = now()
      where d.id in (select destination_id from updated)
    """.update.run.void

  override def markSkipped(id: Long, reason: String): ConnectionIO[Unit] =
    sql"""
      update event_deliveries
      set status = ${EventDeliveryStatus.Skipped},
          lease_owner = null,
          lease_expires_at = null,
          last_error = $reason,
          updated_at = now()
      where id = $id
    """.update.run.void

  override def addAttempt(attempt: DeliveryAttemptWrite): ConnectionIO[Unit] =
    sql"""
      insert into event_delivery_attempts (
        delivery_id,
        attempt_no,
        started_at,
        finished_at,
        duration_ms,
        request_headers,
        request_body_sha256,
        response_status,
        response_headers,
        error_class,
        error_message
      )
      values (
        ${attempt.deliveryId},
        ${attempt.attemptNo},
        ${attempt.startedAt},
        ${attempt.finishedAt},
        ${attempt.durationMs},
        ${attempt.requestHeadersJson}::jsonb,
        ${attempt.requestBodySha256},
        ${attempt.responseStatus},
        ${attempt.responseHeadersJson}::jsonb,
        ${attempt.errorClass},
        ${attempt.errorMessage}
      )
      on conflict (delivery_id, attempt_no) do nothing
    """.update.run.void

  override def listDeliveriesForDestination(
      destinationId: Int,
      limit: Int,
      offset: Int,
  ): ConnectionIO[(List[DeliveryLogEntry], Int)] =
    for {
      total <- sql"""
        select count(*)::int
        from event_deliveries
        where destination_id = $destinationId
      """.query[Int].unique
      items <- sql"""
        select
          d.id,
          d.delivery_id,
          d.event_id,
          o.event_type,
          d.status,
          d.attempt_count,
          d.last_http_status,
          d.last_error,
          d.created_at,
          d.updated_at
        from event_deliveries d
        join event_outbox o on o.id = d.event_outbox_id
        where d.destination_id = $destinationId
        order by d.created_at desc
        limit $limit offset $offset
      """.query[DeliveryLogEntry].to[List]
    } yield (items, total)

  override def listAttemptsForDelivery(
      deliveryId: Long,
      destinationId: Int,
  ): ConnectionIO[List[DeliveryAttemptEntry]] =
    sql"""
      select
        a.id,
        a.attempt_no,
        a.started_at,
        a.finished_at,
        a.duration_ms,
        a.response_status,
        a.error_class,
        a.error_message
      from event_delivery_attempts a
      join event_deliveries d on d.id = a.delivery_id
      where a.delivery_id = $deliveryId
        and d.destination_id = $destinationId
      order by a.attempt_no asc
    """.query[DeliveryAttemptEntry].to[List]

  override def autoDisableDestinationIfNeeded(
      destinationId: Int,
      terminalStatusCode: Option[Int],
      isPermanentFailure: Boolean,
  ): ConnectionIO[Option[String]] =
    sql"""
      with recent_terminal as (
        select
          count(*) filter (where d.status in (${EventDeliveryStatus.FailedPermanent}, ${EventDeliveryStatus.DeadLetter})) as failed_count,
          count(*) as total_count,
          bool_or(d.status = ${EventDeliveryStatus.Succeeded}) as has_success
        from event_deliveries d
        where d.destination_id = $destinationId
          and d.status in (${EventDeliveryStatus.Succeeded}, ${EventDeliveryStatus.FailedPermanent}, ${EventDeliveryStatus.DeadLetter})
          and d.updated_at >= now() - interval '30 minutes'
      ),
      decision as (
        select
          dest.id as destination_id,
          case
            when $isPermanentFailure
              and $terminalStatusCode is not null
              and $terminalStatusCode in (401, 403, 404, 410, 422)
              and dest.consecutive_terminal_failures >= 5
              then 'auto_disabled.permanent_client_error.http_' || $terminalStatusCode::text
            when dest.consecutive_terminal_failures >= 15
              and coalesce(rt.failed_count, 0) >= 20
              and coalesce(rt.total_count, 0) > 0
              and (
                coalesce(rt.failed_count, 0)::numeric
                / nullif(coalesce(rt.total_count, 0)::numeric, 0)
              ) >= 0.95
              and coalesce(rt.has_success, false) = false
              then 'auto_disabled.sustained_terminal_failures'
            else null
          end as disable_reason
        from event_destinations dest
        cross join recent_terminal rt
        where dest.id = $destinationId
          and dest.enabled = true
      ),
      disabled as (
        update event_destinations d
        set enabled = false,
            disabled_by_system = true,
            disabled_reason = decision.disable_reason,
            disabled_at = now(),
            updated_at = now()
        from decision
        where d.id = decision.destination_id
          and decision.disable_reason is not null
        returning d.disabled_reason
      )
      select disabled_reason
      from disabled
    """.query[String].option
}
