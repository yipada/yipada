package yipada.flag.sync

import io.circe.generic.semiauto.*
import io.circe.{Decoder, Encoder}

import java.time.Instant

/**
 * Events emitted when flags or configuration changes in the system.
 * Used to notify connected SSE clients to refresh their cache.
 *
 * The environmentId is used internally for routing/filtering but is NOT
 * included in the SSE payload sent to clients.
 */
sealed trait FlagEvent {
  def environmentId: Int
  def timestamp: Instant
}

/**
 * Event emitted when a single flag was modified.
 *
 * @param environmentId The environment where the change occurred (internal routing only)
 * @param flagKey       The key of the flag that changed
 * @param timestamp     When the change occurred
 */
case class FlagUpdatedEvent(
    environmentId: Int,
    flagKey: String,
    timestamp: Instant,
) extends FlagEvent

/**
 * Event emitted when configuration changed that may affect multiple flags.
 * Clients should re-evaluate all flags.
 *
 * @param environmentId The environment where the change occurred (internal routing only)
 * @param reason        Why the config update occurred (e.g., "segment-modified")
 * @param timestamp     When the change occurred
 */
case class ConfigUpdatedEvent(
    environmentId: Int,
    reason: String,
    timestamp: Instant,
) extends FlagEvent

/**
 * Event emitted when an API key was rotated.
 * Contains the expiration time of the old key to help clients gracefully migrate.
 *
 * @param environmentId The environment where the change occurred (internal routing only)
 * @param validUntil    When the old API key expires (None if immediately invalidated)
 * @param timestamp     When the change occurred
 */
case class ApiKeyRotatedEvent(
    environmentId: Int,
    validUntil: Option[Instant],
    timestamp: Instant,
) extends FlagEvent

object FlagEvent {
  given Encoder[FlagUpdatedEvent]   = deriveEncoder
  given Decoder[FlagUpdatedEvent]   = deriveDecoder
  given Encoder[ConfigUpdatedEvent] = deriveEncoder
  given Decoder[ConfigUpdatedEvent] = deriveDecoder
  given Encoder[ApiKeyRotatedEvent] = deriveEncoder
  given Decoder[ApiKeyRotatedEvent] = deriveDecoder
}

/**
 * Payload from PostgreSQL NOTIFY.
 * Parsed from JSON like:
 *   - {"environmentId": 123, "eventType": "flag-updated", "flagKey": "my-feature"}
 *   - {"environmentId": 123, "eventType": "config-updated", "reason": "segment-modified"}
 *   - {"environmentId": 123, "eventType": "api-key-rotated", "validUntil": "2024-01-28T12:00:00Z"}
 *
 * For backwards compatibility with old triggers, eventType defaults based on flagKey presence:
 *   - If flagKey is present and non-null -> flag-updated
 *   - If flagKey is null/absent -> config-updated with reason "unknown"
 */
case class NotifyPayload(
    environmentId: Int,
    eventType: Option[String],
    flagKey: Option[String],
    reason: Option[String],
    validUntil: Option[Instant],
)

object NotifyPayload {
  given Decoder[NotifyPayload] = deriveDecoder
}
