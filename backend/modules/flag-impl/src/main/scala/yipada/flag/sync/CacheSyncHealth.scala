package yipada.flag.sync

import cats.effect.{Ref, Temporal}
import cats.syntax.all.*

import java.time.Instant

enum CacheSyncStatus {
  case Healthy
  case Degraded
  case Unavailable
}

final case class CacheSyncSnapshot(
    lastSuccessAt: Option[Instant],
    lastFailureAt: Option[Instant],
    lastError: Option[String],
)

object CacheSyncSnapshot {
  val empty: CacheSyncSnapshot = CacheSyncSnapshot(None, None, None)
}

class CacheSyncHealth[F[_]: Temporal] private (
    stateRef: Ref[F, CacheSyncSnapshot]
) {

  def markSuccess: F[Unit] =
    Temporal[F].realTimeInstant.flatMap { now =>
      stateRef.update(_.copy(lastSuccessAt = Some(now), lastError = None))
    }

  def markFailure(error: Throwable): F[Unit] = {
    val errorMessage = Option(error.getMessage).filter(_.nonEmpty).getOrElse(error.getClass.getSimpleName)
    Temporal[F].realTimeInstant.flatMap { now =>
      stateRef.update(_.copy(lastFailureAt = Some(now), lastError = Some(errorMessage)))
    }
  }

  def snapshot: F[CacheSyncSnapshot] =
    stateRef.get

  def status(cacheEntries: Int): F[CacheSyncStatus] =
    snapshot.map { s =>
      if cacheEntries <= 0 then CacheSyncStatus.Unavailable
      else
        (s.lastFailureAt, s.lastSuccessAt) match {
          case (Some(failure), Some(success)) if failure.isAfter(success) => CacheSyncStatus.Degraded
          case (Some(_), None)                                            => CacheSyncStatus.Degraded
          case _                                                          => CacheSyncStatus.Healthy
        }
    }
}

object CacheSyncHealth {
  def create[F[_]: Temporal]: F[CacheSyncHealth[F]] =
    Ref.of[F, CacheSyncSnapshot](CacheSyncSnapshot.empty).map(new CacheSyncHealth[F](_))
}
