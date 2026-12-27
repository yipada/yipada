package yipada.flag.sync

import cats.effect.{Async, Resource}
import cats.syntax.all.*
import io.circe.parser.decode
import org.postgresql.PGNotification
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.postgres.*
import org.typelevel.log4cats.Logger

import java.sql.Connection
import java.time.Instant
import scala.concurrent.duration.*

/**
 * Listens for PostgreSQL NOTIFY events on the 'flag_change' channel.
 * Parses the JSON payload and calls the onEvent callback with FlagEvent.
 *
 * IMPORTANT: `connectionResource` must supply a single dedicated connection that is not shared
 * or recycled, because LISTEN is session state. PostgreSQL LISTEN is also connection-specific -
 * if multiple connections LISTEN, each receives a copy of every notification, causing duplicates.
 *
 * The connection must NOT come from a transaction-mode pooler (pgbouncer). Such a pooler accepts
 * `LISTEN` and then never delivers a notification, which looks identical to an idle channel:
 * the listener stays healthy, queries keep working, and events silently never arrive.
 * See `PostgresDatabase.dedicatedConnection`.
 */
class PostgresListener[F[_]: Async: Logger](
    connectionResource: Resource[F, Connection],
    onEvent: FlagEvent => F[Unit],
    onInvalidate: Int => F[Unit],
    channel: String = "flag_change",
    pollInterval: FiniteDuration = 100.millis,
    keepaliveEveryN: Int = 300, // Every 300 polls = 30 seconds at 100ms
) {
  private val logger = Logger[F]

  /**
   * Runs the listener forever, calling onEvent when notifications arrive.
   * This should be run as a background fiber.
   */
  def runForever: F[Unit] =
    logger.info(s"Starting PostgreSQL LISTEN on channel: $channel") >>
      connectionResource.use { conn =>
        listenAndPoll(conn)
      }.handleErrorWith { e =>
        logger.error(e)(s"PostgreSQL listener error, restarting in 5s...") >>
          Async[F].sleep(5.seconds) >>
          runForever
      }

  private def listenAndPoll(conn: Connection): F[Unit] = {
    // Create a single-connection transactor that reuses the same connection
    val singleConnTransactor = Transactor.fromConnection[F](conn, logHandler = None)

    // Validate connection is actually working before LISTEN
    val validate: ConnectionIO[Unit] = sql"SELECT 1".query[Int].unique.void
    val listen: ConnectionIO[Unit]   = Fragment.const(s"LISTEN $channel").update.run.void

    (validate >> listen).transact(singleConnTransactor) >>
      logger.debug("LISTEN registered, starting poll loop") >>
      pollLoop(singleConnTransactor, 0)
  }

  private def pollLoop(xa: Transactor[F], counter: Int): F[Unit] =
    for {
      notifications <- PHC.pgGetNotifications.transact(xa)
      _             <- processNotifications(notifications)
      _             <- Async[F].sleep(pollInterval)
      _             <-
        if counter >= keepaliveEveryN then
          // Send keepalive to detect dead connections
          sql"SELECT 1".query[Int].unique.transact(xa) >> pollLoop(xa, 0)
        else pollLoop(xa, counter + 1)
    } yield ()

  private def parsePayload(payload: String): Either[io.circe.Error, FlagEvent] =
    decode[NotifyPayload](payload).map { p =>
      val now = Instant.now()

      // Determine event type from explicit field or infer from flagKey presence
      val eventType = p.eventType.getOrElse {
        if (p.flagKey.isDefined) "flag-updated" else "config-updated"
      }

      eventType match {
        case "flag-updated" =>
          // flagKey should be present for flag-updated events
          FlagUpdatedEvent(
            environmentId = p.environmentId,
            flagKey = p.flagKey.getOrElse("unknown"),
            timestamp = now,
          )
        case "api-key-rotated" =>
          ApiKeyRotatedEvent(
            environmentId = p.environmentId,
            validUntil = p.validUntil,
            timestamp = now,
          )
        case _ =>
          // config-updated or any other type
          ConfigUpdatedEvent(
            environmentId = p.environmentId,
            reason = p.reason.getOrElse("unknown"),
            timestamp = now,
          )
      }
    }

  private def processNotifications(notifications: List[PGNotification]): F[Unit] =
    if notifications.nonEmpty then {
      val parsed       = notifications.map(n => n.getParameter -> parsePayload(n.getParameter))
      val events       = parsed.collect { case (_, Right(event)) => event }
      val failures     = parsed.collect { case (raw, Left(error)) => raw -> error }
      val uniqueEnvIds = events.map(_.environmentId).distinct
      logger.info(
        s"Received ${notifications.size} notification(s), parsed ${events.size} event(s) for ${uniqueEnvIds.size} environment(s)"
      ) >>
        // Without this, an undecodable payload is indistinguishable from an idle channel.
        failures.traverse_ { (raw, error) =>
          logger.error(error)(s"Failed to decode flag_change payload, dropping notification: $raw")
        } >>
        uniqueEnvIds.traverse_(onInvalidate) >> // Invalidate affected environments
        events.traverse_(onEvent)               // Then publish each event
    } else Async[F].unit
}

object PostgresListener {

  /** Create a listener using a dedicated connection from the provided resource */
  def apply[F[_]: Async: Logger](
      connectionResource: Resource[F, Connection],
      onEvent: FlagEvent => F[Unit],
      onInvalidate: Int => F[Unit],
      channel: String = "flag_change",
  ): PostgresListener[F] =
    new PostgresListener[F](connectionResource, onEvent, onInvalidate, channel)

  // NOTE: there was previously a `fromTransactor` helper that borrowed a connection from the
  // application's Hikari pool via `transactor.connect(transactor.kernel)`. It is deliberately
  // gone: in production that pool points at a transaction-mode pgbouncer, so LISTEN was accepted
  // and no notification was ever delivered. Pass a dedicated, direct connection instead.
}
