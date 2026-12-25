package yipada.flag.sync

import cats.effect.Concurrent
import cats.syntax.all.*
import fs2.Stream
import fs2.concurrent.Topic

/**
 * Broadcasts flag events to multiple subscribers using fs2.Topic.
 * Each SSE client gets its own subscription stream.
 *
 * Deduplication is handled at the PostgreSQL level by removing the 'table'
 * field from the NOTIFY payload, allowing pg_notify's built-in deduplication.
 */
class FlagChangeBroadcaster[F[_]: Concurrent] private (
    topic: Topic[F, FlagEvent]
) {

  /** Publish an event to all subscribers */
  def publish(event: FlagEvent): F[Unit] =
    topic.publish1(event).void

  /** Subscribe to flag events */
  def subscribe: Stream[F, FlagEvent] =
    topic.subscribe(16) // Buffer up to 16 events per subscriber
}

object FlagChangeBroadcaster {

  /** Create a new broadcaster */
  def create[F[_]: Concurrent]: F[FlagChangeBroadcaster[F]] =
    Topic[F, FlagEvent].map(new FlagChangeBroadcaster[F](_))
}
