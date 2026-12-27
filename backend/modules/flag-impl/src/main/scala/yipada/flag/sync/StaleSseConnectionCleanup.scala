package yipada.flag.sync

import cats.effect.Async
import cats.syntax.all.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.util.transactor.Transactor
import org.typelevel.log4cats.Logger
import yipada.flag.db.UsageMetricsRepo

import scala.concurrent.duration.*

/**
 * Background job that cleans up stale SSE connections.
 *
 * During rolling deployments, if server shutdown exceeds the timeout (e.g., 5 seconds),
 * SSE connection finalizers may not run, leaving stale rows in sdk_sse_connections
 * with disconnected_at IS NULL.
 *
 * This job periodically finds such stale connections (based on last_accumulated_at)
 * and marks them as disconnected, accumulating their remaining connection time.
 */
class StaleSseConnectionCleanup[F[_]: Async: Logger](
    usageMetricsRepo: UsageMetricsRepo[ConnectionIO],
    xa: Transactor[F],
    stalenessThresholdSeconds: Int = 45,
    cleanupInterval: FiniteDuration = 60.seconds,
) {
  private val logger = Logger[F]

  def runForever: F[Unit] =
    logger.info(
      s"Starting stale SSE connection cleanup (threshold: ${stalenessThresholdSeconds}s, interval: $cleanupInterval)"
    ) >>
      runLoop.handleErrorWith { e =>
        logger.error(e)("Stale connection cleanup error, restarting in 30s...") >>
          Async[F].sleep(30.seconds) >>
          runForever
      }

  private def runLoop: F[Unit] =
    Async[F].sleep(cleanupInterval) >>
      runCleanup >>
      runLoop

  private def runCleanup: F[Unit] =
    usageMetricsRepo.closeStaleConnections(stalenessThresholdSeconds).transact(xa).flatMap {
      case 0 => Async[F].unit
      case n => logger.info(s"Closed $n stale SSE connection(s)")
    }
}

object StaleSseConnectionCleanup {
  def apply[F[_]: Async: Logger](
      usageMetricsRepo: UsageMetricsRepo[ConnectionIO],
      xa: Transactor[F],
  ): StaleSseConnectionCleanup[F] =
    new StaleSseConnectionCleanup(usageMetricsRepo, xa)
}
