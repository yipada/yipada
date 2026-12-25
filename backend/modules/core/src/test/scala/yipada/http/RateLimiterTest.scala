package yipada.http

import cats.effect.testing.scalatest.AsyncIOSpec
import cats.effect.{IO, Ref}
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers

class RateLimiterTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  it should "put unseen keys into a shared overflow bucket once the table is full" in {
    val full = (0 until RateLimiter.MaxBuckets).map(i => s"k$i" -> RateLimiter.TokenBucket(1.0, 0L)).toMap
    for {
      state <- Ref.of[IO, Map[String, RateLimiter.TokenBucket]](full)
      limiter = new RateLimiter[IO](state, maxTokens = 2.0, refillRate = 0.0001)
      _       <- limiter.allow("new-1")
      _       <- limiter.allow("new-2")
      third   <- limiter.allow("new-3")
      buckets <- state.get
    } yield {
      buckets.size shouldBe RateLimiter.MaxBuckets + 1
      buckets.contains(RateLimiter.OverflowKey) shouldBe true
      buckets.contains("new-1") shouldBe false
      // Two tokens in the overflow bucket are used up by new-1 and new-2
      third.allowed shouldBe false
    }
  }

  it should "still track existing keys when the table is full" in {
    val full = (0 until RateLimiter.MaxBuckets).map(i => s"k$i" -> RateLimiter.TokenBucket(1.0, 0L)).toMap
    for {
      state <- Ref.of[IO, Map[String, RateLimiter.TokenBucket]](full)
      limiter = new RateLimiter[IO](state, maxTokens = 2.0, refillRate = 0.0001)
      result  <- limiter.allow("k5")
      buckets <- state.get
    } yield {
      result.allowed shouldBe true
      buckets.size shouldBe RateLimiter.MaxBuckets
    }
  }
}
