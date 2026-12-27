package yipada.flag.sync

import cats.effect.Async
import cats.syntax.all.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.util.transactor.Transactor
import org.typelevel.log4cats.Logger
import yipada.flag.cache.FlagCache
import yipada.flag.db.FlagRepo

import scala.concurrent.duration.*

/**
 * Periodically reloads all environments from the database into cache.
 *
 * This acts as a fallback for missed LISTEN/NOTIFY events and provides
 * explicit health signal updates for successful/failed sync cycles.
 */
class PeriodicFlagSync[F[_]: Async: Logger](
    readModelRepo: FlagRepo[ConnectionIO],
    flagCache: FlagCache[F],
    xa: Transactor[F],
    syncHealth: CacheSyncHealth[F],
    interval: FiniteDuration = 1.minute,
) {
  private val logger = Logger[F]

  def runForever: F[Unit] =
    logger.info(s"Starting periodic cache sync (interval: $interval)") >>
      runOnce >>
      (Async[F].sleep(interval) >> runOnce).foreverM

  private def runOnce: F[Unit] =
    readModelRepo.listAll
      .transact(xa)
      .flatTap(envs => flagCache.storeAll(envs))
      .flatTap(_ => syncHealth.markSuccess)
      .flatMap(envs => logger.debug(s"Periodic cache sync succeeded (${envs.size} environment(s))"))
      .handleErrorWith { err =>
        syncHealth.markFailure(err) >>
          logger.warn(err)("Periodic cache sync failed")
      }
}

object PeriodicFlagSync {
  def apply[F[_]: Async: Logger](
      readModelRepo: FlagRepo[ConnectionIO],
      flagCache: FlagCache[F],
      xa: Transactor[F],
      syncHealth: CacheSyncHealth[F],
  ): PeriodicFlagSync[F] =
    new PeriodicFlagSync(readModelRepo, flagCache, xa, syncHealth)
}
