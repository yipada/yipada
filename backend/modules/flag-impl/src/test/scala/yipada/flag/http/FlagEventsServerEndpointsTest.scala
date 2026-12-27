package yipada.flag.http

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.*
import org.http4s.implicits.*
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.ci.CIStringSyntax
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import sttp.tapir.server.http4s.Http4sServerInterpreter
import yipada.core.Crypto
import yipada.core.model.FlagValueType
import yipada.flag.cache.FlagCache
import yipada.flag.http.endpoints.{FlagEventsServerEndpoints, SseMetricsCallbacks}
import yipada.flag.model.{Environment, Flag, SdkTelemetry}
import yipada.flag.sync.FlagChangeBroadcaster

class FlagEventsServerEndpointsTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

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
    id = 42,
    projectId = 1,
    organizationId = 1,
    projectName = "test-project",
    name = "Development",
    apiKeys = Seq("hashed-test-key"),
    flags = Seq(testFlag),
    segments = Seq.empty,
  )

  // Mock FlagCache
  private def mockCache(apiKeyToEnv: Map[String, Environment]): FlagCache[IO] =
    new FlagCache[IO] {
      def getEnvironmentByApiKey(apiKey: String): IO[Option[Environment]] =
        IO.pure(apiKeyToEnv.get(apiKey))

      def getOrLoadByApiKey(apiKey: String, loader: String => IO[Option[Environment]]): IO[Option[Environment]] =
        getEnvironmentByApiKey(apiKey).flatMap {
          case Some(env) => IO.pure(Some(env))
          case None      => loader(apiKey)
        }
      def storeEnvironment(environment: Environment): IO[Unit] = IO.unit
      def invalidateEnvironment(envId: Int): IO[Unit]          = IO.unit
      def getETag(apiKey: String): IO[Option[String]]          = IO.pure(None)
      def storeAll(environments: List[Environment]): IO[Unit]  = IO.unit
      def clear: IO[Unit]                                      = IO.unit
    }

  // Mock loader that always returns None (tests use cache directly)
  private val noopLoader: String => IO[Option[Environment]] = _ => IO.pure(None)

  // Noop SSE metrics callbacks for testing
  private val noopMetricsCallbacks: SseMetricsCallbacks[IO] = SseMetricsCallbacks[IO](
    onConnect = (_: Environment, _: String, _: SdkTelemetry, _: Option[String]) => IO.pure(0),
    onDisconnect = (_: Int) => IO.unit,
    onEvent = (_: Environment) => IO.unit,
    onHeartbeat = (_: Environment, _: Int) => IO.unit,
  )

  // Create broadcaster and routes for testing
  private def createRoutes(cache: FlagCache[IO]): IO[HttpRoutes[IO]] =
    FlagChangeBroadcaster.create[IO].map { broadcaster =>
      val endpoints = FlagEventsServerEndpoints[IO](broadcaster, cache, noopLoader, noopMetricsCallbacks)
      Http4sServerInterpreter[IO]().toRoutes(endpoints.all)
    }

  // ==================== header validation tests ====================

  "FlagEventsServerEndpoints" should "return 400 when X-API-Key header is missing" in {
    val cache   = mockCache(Map.empty)
    val request = Request[IO](Method.GET, uri"/api/v1/flags/events")

    createRoutes(cache).flatMap { routes =>
      routes.run(request).value
    }.asserting {
      case Some(response) =>
        response.status shouldBe Status.BadRequest
      case None =>
        fail("Expected a response")
    }
  }

  it should "return 403 when API key is invalid" in {
    val cache   = mockCache(Map.empty) // No valid keys
    val request = Request[IO](Method.GET, uri"/api/v1/flags/events")
      .putHeaders(Header.Raw(ci"X-API-Key", "invalid-key"))

    createRoutes(cache).flatMap { routes =>
      routes.run(request).value
    }.asserting {
      case Some(response) =>
        response.status shouldBe Status.Forbidden
      case None =>
        fail("Expected a response")
    }
  }

  it should "return 200 with text/event-stream content type for valid API key" in {
    val cache   = mockCache(Map(Crypto.sha256("valid-api-key") -> testEnvironment))
    val request = Request[IO](Method.GET, uri"/api/v1/flags/events")
      .putHeaders(Header.Raw(ci"X-API-Key", "valid-api-key"))

    createRoutes(cache).flatMap { routes =>
      routes.run(request).value
    }.asserting {
      case Some(response) =>
        response.status shouldBe Status.Ok
        response.contentType.map(_.mediaType) shouldBe Some(MediaType.`text/event-stream`)
      case None =>
        fail("Expected a response")
    }
  }

  it should "return None for non-matching routes" in {
    val cache   = mockCache(Map.empty)
    val request = Request[IO](Method.GET, uri"/api/v1/other/path")

    createRoutes(cache).flatMap { routes =>
      routes.run(request).value
    }.asserting { result =>
      result shouldBe None
    }
  }

  it should "return 405 for POST requests to events endpoint" in {
    val cache   = mockCache(Map.empty)
    val request = Request[IO](Method.POST, uri"/api/v1/flags/events")
      .putHeaders(Header.Raw(ci"X-API-Key", "any-key"))

    createRoutes(cache).flatMap { routes =>
      routes.run(request).value
    }.asserting {
      case Some(response) =>
        // Tapir returns 405 Method Not Allowed for wrong HTTP method
        response.status shouldBe Status.MethodNotAllowed
      case None =>
        // Or it may return None if no route matches
        succeed
    }
  }

  it should "end the stream once the API key no longer resolves to the environment" in {
    val hashed = Crypto.sha256("valid-api-key")
    for {
      keys <- cats.effect.Ref.of[IO, Map[String, Environment]](Map(hashed -> testEnvironment))
      cache = new FlagCache[IO] {
        def getEnvironmentByApiKey(apiKey: String): IO[Option[Environment]] = keys.get.map(_.get(apiKey))
        def getOrLoadByApiKey(apiKey: String, loader: String => IO[Option[Environment]]): IO[Option[Environment]] =
          getEnvironmentByApiKey(apiKey)
        def storeEnvironment(environment: Environment): IO[Unit] = IO.unit
        def invalidateEnvironment(envId: Int): IO[Unit]          = IO.unit
        def getETag(apiKey: String): IO[Option[String]]          = IO.pure(None)
        def storeAll(environments: List[Environment]): IO[Unit]  = IO.unit
        def clear: IO[Unit]                                      = IO.unit
      }
      broadcaster <- FlagChangeBroadcaster.create[IO]
      endpoints = FlagEventsServerEndpoints[IO](
        broadcaster,
        cache,
        noopLoader,
        noopMetricsCallbacks,
        heartbeatInterval = scala.concurrent.duration.DurationInt(50).millis,
      )
      routes  = Http4sServerInterpreter[IO]().toRoutes(endpoints.all)
      request = Request[IO](Method.GET, uri"/api/v1/flags/events").putHeaders(
        Header.Raw(ci"X-API-Key", "valid-api-key")
      )
      response <- routes.run(request).value.map(_.getOrElse(fail("Expected a response")))
      // revoke the key while the client is connected, the stream must then terminate by itself
      _ <- keys.set(Map.empty).delayBy(scala.concurrent.duration.DurationInt(120).millis).start
      _ <- response.body.compile.drain.timeout(scala.concurrent.duration.DurationInt(5).seconds)
    } yield succeed
  }
}
