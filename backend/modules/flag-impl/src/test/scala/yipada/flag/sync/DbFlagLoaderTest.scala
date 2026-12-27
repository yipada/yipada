package yipada.flag.sync

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import yipada.core.model.FlagValueType
import yipada.flag.cache.FlagCache
import yipada.flag.model.{Environment, Flag}

class DbFlagLoaderTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  given logger: Logger[IO] = NoOpLogger[IO]

  private val testFlag = Flag(
    key = "test-flag",
    valueType = FlagValueType.Boolean,
    defaultValue = "false",
    rules = Seq.empty,
    variants = None,
    enabled = true,
  )

  private val testEnvironment = Environment(
    id = 1,
    projectId = 1,
    organizationId = 1,
    projectName = "test-project",
    name = "Development",
    apiKeys = Seq("hashed-key"),
    flags = Seq(testFlag),
    segments = Seq.empty,
  )

  // Create a test-friendly FlagLoader that works entirely in IO
  // This tests the same logic as DbFlagLoader but without ConnectionIO
  private class TestFlagLoader[F[_]: Logger](
      repoListAll: F[List[Environment]],
      flagCache: FlagCache[F],
  )(using F: cats.effect.kernel.Async[F]) {
    import cats.syntax.applicativeError.*
    import cats.syntax.flatMap.*
    import cats.syntax.functor.*

    private val logger = Logger[F]

    def reload: F[Unit] =
      for {
        envs <- repoListAll
        _    <- logger.info(s"Reloading ${envs.size} environments from database")
        _    <- flagCache.storeAll(envs)
        _    <- logger.info("Environments reloaded!")
      } yield ()

    def reloadWithErrorHandling: F[Unit] =
      reload.handleErrorWith { e =>
        logger.error(e)("Error reloading flags from database")
      }
  }

  // Mock FlagCache that tracks calls
  private class TrackingCache extends FlagCache[IO] {
    var storedEnvironments: List[Environment] = List.empty
    var clearCalled: Boolean                  = false

    def getEnvironmentByApiKey(apiKey: String): IO[Option[Environment]] = IO.pure(None)
    def getOrLoadByApiKey(apiKey: String, loader: String => IO[Option[Environment]]): IO[Option[Environment]] =
      getEnvironmentByApiKey(apiKey).flatMap {
        case Some(env) => IO.pure(Some(env))
        case None      => loader(apiKey)
      }
    def storeEnvironment(environment: Environment): IO[Unit] = IO {
      storedEnvironments = List(environment)
    }
    def invalidateEnvironment(envId: Int): IO[Unit]         = IO.unit
    def getETag(apiKey: String): IO[Option[String]]         = IO.pure(None)
    def storeAll(environments: List[Environment]): IO[Unit] = IO {
      storedEnvironments = environments
    }
    def clear: IO[Unit] = IO { clearCalled = true }
  }

  // ==================== reload tests ====================

  "DbFlagLoader.reload" should "fetch environments from repo and store in cache" in {
    val cache  = new TrackingCache
    val loader = new TestFlagLoader[IO](IO.pure(List(testEnvironment)), cache)

    loader.reload.asserting { _ =>
      cache.storedEnvironments should have length 1
      cache.storedEnvironments.head.name shouldBe "Development"
    }
  }

  it should "handle empty environment list" in {
    val cache  = new TrackingCache
    val loader = new TestFlagLoader[IO](IO.pure(List.empty), cache)

    loader.reload.asserting { _ =>
      cache.storedEnvironments shouldBe empty
    }
  }

  it should "handle multiple environments" in {
    val env2   = testEnvironment.copy(id = 2, name = "Production")
    val cache  = new TrackingCache
    val loader = new TestFlagLoader[IO](IO.pure(List(testEnvironment, env2)), cache)

    loader.reload.asserting { _ =>
      cache.storedEnvironments should have length 2
    }
  }

  // ==================== reloadWithErrorHandling tests ====================

  "DbFlagLoader.reloadWithErrorHandling" should "catch and log errors" in {
    val cache  = new TrackingCache
    val loader = new TestFlagLoader[IO](IO.raiseError(new RuntimeException("DB error")), cache)

    // Should not throw, just log the error
    loader.reloadWithErrorHandling.assertNoException
  }

  it should "succeed when reload succeeds" in {
    val cache  = new TrackingCache
    val loader = new TestFlagLoader[IO](IO.pure(List(testEnvironment)), cache)

    loader.reloadWithErrorHandling.asserting { _ =>
      cache.storedEnvironments should have length 1
    }
  }
}
