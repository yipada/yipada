package yipada.flag.http.endpoints

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.Json
import io.circe.parser.decode
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import sttp.client3.*
import sttp.client3.testing.SttpBackendStub
import sttp.monad.MonadError
import sttp.tapir.integ.cats.effect.CatsMonadError
import sttp.tapir.server.stub.TapirStubInterpreter
import yipada.flag.FlagService
import yipada.flag.cache.FlagCache
import yipada.flag.model.*
import yipada.metrics.Metrics

class OFREPServerEndpointsTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  given ioMonadError: MonadError[IO] = new CatsMonadError[IO]

  private def noopMetrics: Metrics[IO] = new Metrics[IO] {
    def flagEvaluationTotal(org: String, project: String, env: String, flagKey: String, result: String): IO[Unit] =
      IO.unit
    def flagEvaluationDuration(
        org: String,
        project: String,
        env: String,
        flagKey: String,
        durationSeconds: Double,
    ): IO[Unit]                                                                  = IO.unit
    def flagCacheHit: IO[Unit]                                                   = IO.unit
    def flagCacheMiss: IO[Unit]                                                  = IO.unit
    def sseConnectionActive(org: String, project: String, env: String): IO[Unit] = IO.unit
    def sseConnectionClosed(org: String, project: String, env: String): IO[Unit] = IO.unit
  }

  private def noopCache: FlagCache[IO] = new FlagCache[IO] {
    def getEnvironmentByApiKey(apiKey: String): IO[Option[Environment]] = IO.pure(None)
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

  private def noopOnRequest: (Environment, Boolean) => IO[Unit] = (_, _) => IO.unit

  private def mockFlagService(
      evaluateFlagResult: Either[OFREPError, EvaluationSuccess],
      evaluateFlagsResult: Either[OFREPError, BulkEvaluationSuccess],
  ): FlagService[IO] =
    new FlagService[IO](noopCache, noopMetrics, onRequest = noopOnRequest) {
      override def evaluateFlagOFREP(
          apiKey: String,
          flagKey: String,
          ctx: EvaluationContext,
          telemetry: SdkTelemetry,
      ): IO[Either[OFREPError, EvaluationSuccess]] =
        IO.pure(evaluateFlagResult)

      override def evaluateFlagsOFREP(
          apiKey: String,
          ctx: EvaluationContext,
          telemetry: SdkTelemetry,
      ): IO[Either[OFREPError, BulkEvaluationSuccess]] =
        IO.pure(evaluateFlagsResult)
    }

  private val jsonRequest = basicRequest
    .response(asStringAlways)
    .header("Content-Type", "application/json")

  // ==================== evaluateFlag tests ====================

  "OFREP evaluateFlag" should "return 200 with successful evaluation" in {
    val success = EvaluationSuccess("test-flag", Some(Json.fromBoolean(true)), Reason.Default, Some("default"))
    val service = mockFlagService(
      evaluateFlagResult = Right(success),
      evaluateFlagsResult = Right(BulkEvaluationSuccess(Seq.empty, None)),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlag)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags/test-flag")
      .header("X-API-Key", "valid-api-key")
      .body("""{"context":{"targetingKey":"user-1"}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[EvaluationSuccess](response.body)
        result.toOption.get.key shouldBe "test-flag"
        result.toOption.get.value shouldBe Some(Json.fromBoolean(true))
        result.toOption.get.reason shouldBe Reason.Default
      }
  }

  it should "return 401 for unauthorized API key" in {
    val service = mockFlagService(
      evaluateFlagResult = Left(OFREPError.Unauthorized),
      evaluateFlagsResult = Right(BulkEvaluationSuccess(Seq.empty, None)),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlag)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags/test-flag")
      .header("X-API-Key", "invalid-api-key")
      .body("""{"context":{"targetingKey":"user-1"}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 401
      }
  }

  it should "return 404 when flag not found" in {
    val failure = EvaluationFailure("nonexistent", ErrorCode.FlagNotFound, Some("Flag not found"))
    val service = mockFlagService(
      evaluateFlagResult = Left(OFREPError.NotFound(failure)),
      evaluateFlagsResult = Right(BulkEvaluationSuccess(Seq.empty, None)),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlag)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags/nonexistent")
      .header("X-API-Key", "valid-api-key")
      .body("""{"context":{"targetingKey":"user-1"}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 404
        val result = decode[EvaluationFailure](response.body)
        result.toOption.get.errorCode shouldBe ErrorCode.FlagNotFound
      }
  }

  it should "return success with typed integer value" in {
    val success = EvaluationSuccess("int-flag", Some(Json.fromInt(42)), Reason.Default, Some("default"))
    val service = mockFlagService(
      evaluateFlagResult = Right(success),
      evaluateFlagsResult = Right(BulkEvaluationSuccess(Seq.empty, None)),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlag)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags/int-flag")
      .header("X-API-Key", "valid-api-key")
      .body("""{"context":{"targetingKey":"user-1"}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[EvaluationSuccess](response.body)
        result.toOption.get.value shouldBe Some(Json.fromInt(42))
      }
  }

  // ==================== evaluateFlags (bulk) tests ====================

  "OFREP evaluateFlags" should "return 200 with bulk evaluation results" in {
    val flags = Seq(
      EvaluationResult.Success(EvaluationSuccess("flag-1", Some(Json.fromBoolean(true)), Reason.Default, None)),
      EvaluationResult.Success(
        EvaluationSuccess("flag-2", Some(Json.fromString("value")), Reason.TargetingMatch, Some("rule-0"))
      ),
    )
    val service = mockFlagService(
      evaluateFlagResult = Right(EvaluationSuccess("", None, "", None)),
      evaluateFlagsResult = Right(BulkEvaluationSuccess(flags, None)),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlags)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags")
      .header("X-API-Key", "valid-api-key")
      .body("""{"context":{"targetingKey":"user-1"}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[BulkEvaluationSuccess](response.body)
        result.toOption.get.flags should have length 2
      }
  }

  it should "return 401 for unauthorized API key" in {
    val service = mockFlagService(
      evaluateFlagResult = Right(EvaluationSuccess("", None, "", None)),
      evaluateFlagsResult = Left(OFREPError.Unauthorized),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlags)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags")
      .header("X-API-Key", "invalid-api-key")
      .body("""{"context":{"targetingKey":"user-1"}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 401
      }
  }

  it should "return empty flags list for environment with no flags" in {
    val service = mockFlagService(
      evaluateFlagResult = Right(EvaluationSuccess("", None, "", None)),
      evaluateFlagsResult = Right(BulkEvaluationSuccess(Seq.empty, None)),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlags)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags")
      .header("X-API-Key", "valid-api-key")
      .body("""{"context":{"targetingKey":"user-1"}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[BulkEvaluationSuccess](response.body)
        result.toOption.get.flags shouldBe empty
      }
  }

  it should "accept context with properties" in {
    val flags = Seq(
      EvaluationResult.Success(
        EvaluationSuccess("flag-1", Some(Json.fromBoolean(true)), Reason.TargetingMatch, Some("rule-0"))
      )
    )
    val service = mockFlagService(
      evaluateFlagResult = Right(EvaluationSuccess("", None, "", None)),
      evaluateFlagsResult = Right(BulkEvaluationSuccess(flags, None)),
    )
    val endpoints = OFREPServerEndpoints[IO](service)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.evaluateFlags)
      .backend()

    jsonRequest
      .post(uri"http://test/ofrep/v1/evaluate/flags")
      .header("X-API-Key", "valid-api-key")
      .body("""{"context":{"targetingKey":"user-1","country":"SE","age":25}}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }
}
