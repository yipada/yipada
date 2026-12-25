package yipada.flag.sync

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers

class CacheSyncHealthTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  "CacheSyncHealth" should "report unavailable when cache is empty" in {
    for {
      health  <- CacheSyncHealth.create[IO]
      status0 <- health.status(cacheEntries = 0)
      _       <- health.markSuccess
      status1 <- health.status(cacheEntries = 0)
    } yield {
      status0 shouldBe CacheSyncStatus.Unavailable
      status1 shouldBe CacheSyncStatus.Unavailable
    }
  }

  it should "report healthy when cache has data and no newer failure exists" in {
    for {
      health <- CacheSyncHealth.create[IO]
      _      <- health.markSuccess
      status <- health.status(cacheEntries = 2)
    } yield status shouldBe CacheSyncStatus.Healthy
  }

  it should "report degraded when latest sync result is a failure and cache has data" in {
    for {
      health <- CacheSyncHealth.create[IO]
      _      <- health.markSuccess
      _      <- health.markFailure(new RuntimeException("sync failed"))
      status <- health.status(cacheEntries = 3)
    } yield status shouldBe CacheSyncStatus.Degraded
  }

  it should "return to healthy after a later successful sync" in {
    for {
      health <- CacheSyncHealth.create[IO]
      _      <- health.markFailure(new RuntimeException("sync failed"))
      _      <- health.markSuccess
      status <- health.status(cacheEntries = 1)
    } yield status shouldBe CacheSyncStatus.Healthy
  }
}
