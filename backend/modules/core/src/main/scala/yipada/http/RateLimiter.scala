package yipada.http

import cats.effect.*
import cats.effect.syntax.spawn.*
import cats.syntax.all.*

import scala.concurrent.duration.*

class RateLimiter[F[_]: Temporal](
    state: Ref[F, Map[String, RateLimiter.TokenBucket]],
    maxTokens: Double,
    refillRate: Double,
) {

  def allow(key: String): F[RateLimiter.Result] =
    Temporal[F].realTimeInstant.flatMap { now =>
      val nowNanos = now.getEpochSecond * 1_000_000_000L + now.getNano
      state.modify { allBuckets =>
        // Bound memory: once the table is full, unseen keys share a single overflow bucket, so a flood of random keys
        // can neither grow the map nor get a fresh bucket each.
        val key0 =
          if allBuckets.contains(key) || allBuckets.size < RateLimiter.MaxBuckets then key else RateLimiter.OverflowKey
        val buckets   = allBuckets
        val bucket    = buckets.getOrElse(key0, RateLimiter.TokenBucket(maxTokens, nowNanos))
        val elapsed   = (nowNanos - bucket.lastRefillNanos).toDouble / 1_000_000_000.0
        val newTokens = math.min(maxTokens, bucket.tokens + elapsed * refillRate)
        if (newTokens >= 1.0) {
          val remaining = newTokens - 1.0
          val updated   = RateLimiter.TokenBucket(remaining, nowNanos)
          (buckets.updated(key0, updated), RateLimiter.Result(allowed = true, maxTokens, remaining, refillRate))
        } else {
          val updated   = RateLimiter.TokenBucket(newTokens, nowNanos)
          val resetSecs = math.ceil((1.0 - newTokens) / refillRate)
          (
            buckets.updated(key0, updated),
            RateLimiter.Result(allowed = false, maxTokens, newTokens, refillRate, resetSecs),
          )
        }
      }
    }
}

object RateLimiter {

  private[http] val MaxBuckets  = 100_000
  private[http] val OverflowKey = "__overflow__"

  case class Result(
      allowed: Boolean,
      limit: Double,
      remaining: Double,
      refillRate: Double,
      resetSeconds: Double = 0.0,
  )

  private[http] case class TokenBucket(tokens: Double, lastRefillNanos: Long)

  def create[F[_]: Temporal](maxTokens: Double, refillRate: Double): Resource[F, RateLimiter[F]] =
    for {
      state <- Resource.eval(Ref.of[F, Map[String, TokenBucket]](Map.empty))
      limiter = new RateLimiter[F](state, maxTokens, refillRate)
      _ <- pruneLoop(state).background
    } yield limiter

  private def pruneLoop[F[_]: Temporal](state: Ref[F, Map[String, TokenBucket]]): F[Unit] = {
    val prune: F[Unit] =
      Temporal[F].realTimeInstant.flatMap { now =>
        val nowNanos  = now.getEpochSecond * 1_000_000_000L + now.getNano
        val threshold = 5.minutes.toNanos
        state.update(_.filter { case (_, bucket) =>
          (nowNanos - bucket.lastRefillNanos) < threshold
        })
      }

    (Temporal[F].sleep(60.seconds) *> prune).foreverM
  }
}
