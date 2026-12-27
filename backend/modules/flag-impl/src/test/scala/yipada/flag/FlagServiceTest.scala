package yipada.flag

import cats.Id
import cats.effect.Clock
import io.circe.Json
import org.scalatest.OptionValues
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.core.Crypto
import yipada.core.model.{FlagValueType, MatchCondition, MatchType, Variant, Variants}
import yipada.flag.FlagService
import yipada.flag.cache.FlagCache
import yipada.flag.model.{
  ClientType,
  Environment,
  ErrorCode,
  EvaluationContext,
  Flag as ReadFlag,
  FlagRule,
  FlagRuleCondition,
  OFREPError,
  Reason,
  SdkTelemetry,
  Segment,
}
import yipada.metrics.Metrics

import java.util.concurrent.TimeUnit
import scala.concurrent.duration.FiniteDuration

class FlagServiceTest extends AnyFlatSpec with Matchers with OptionValues {

  // Clock instance for Id (synchronous tests)
  private given Clock[Id] with {
    def applicative                   = cats.catsInstancesForId
    def monotonic: Id[FiniteDuration] = FiniteDuration(System.nanoTime(), TimeUnit.NANOSECONDS)
    def realTime: Id[FiniteDuration]  = FiniteDuration(System.currentTimeMillis(), TimeUnit.MILLISECONDS)
  }

  // Test fixtures
  private val testApiKey    = "test-api-key"
  private val testProject   = "test-project"
  private val testEnvName   = "test-env"
  private val testTelemetry = SdkTelemetry("test-sdk", "1.0.0", ClientType.Native)

  private def noopMetrics: Metrics[Id] = new Metrics[Id] {
    def flagEvaluationTotal(org: String, project: String, env: String, flagKey: String, result: String): Id[Unit] = ()
    def flagEvaluationDuration(
        org: String,
        project: String,
        env: String,
        flagKey: String,
        durationSeconds: Double,
    ): Id[Unit]                                                                  = ()
    def flagCacheHit: Id[Unit]                                                   = ()
    def flagCacheMiss: Id[Unit]                                                  = ()
    def sseConnectionActive(org: String, project: String, env: String): Id[Unit] = ()
    def sseConnectionClosed(org: String, project: String, env: String): Id[Unit] = ()
  }

  private def noopOnRequest: (Environment, Boolean) => Id[Unit] = (_, _) => ()

  private val testApiKeyHash = Crypto.sha256(testApiKey)

  private def cacheWith(env: Option[Environment]): FlagCache[Id] = new FlagCache[Id] {
    def getEnvironmentByApiKey(apiKey: String): Id[Option[Environment]] =
      if apiKey == testApiKeyHash then env else None
    def getOrLoadByApiKey(apiKey: String, loader: String => Id[Option[Environment]]): Id[Option[Environment]] =
      getEnvironmentByApiKey(apiKey).orElse(loader(apiKey))
    def storeEnvironment(environment: Environment): Id[Unit] = ()
    def invalidateEnvironment(envId: Int): Id[Unit]          = ()
    def getETag(apiKey: String): Id[Option[String]]          = None
    def storeAll(environments: List[Environment]): Id[Unit]  = ()
    def clear: Id[Unit]                                      = ()
  }

  private def mkFlag(
      key: String,
      defaultValue: String = "default",
      rules: Seq[FlagRule] = Seq.empty,
      variants: Option[Variants] = None,
      enabled: Boolean = true,
  ): ReadFlag = ReadFlag(
    key = key,
    valueType = FlagValueType.String,
    defaultValue = defaultValue,
    rules = rules,
    variants = variants,
    enabled = enabled,
  )

  private def mkEnv(flags: Seq[ReadFlag], segments: Seq[Segment] = Seq.empty): Environment =
    Environment(
      id = 1,
      projectId = 1,
      organizationId = 1,
      projectName = testProject,
      name = testEnvName,
      apiKeys = Seq(testApiKey),
      flags = flags,
      segments = segments,
    )

  // Helper to create a condition-based FlagRule
  private def mkRule(matchType: MatchType, key: String, value: String, flagValue: String): FlagRule =
    FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition(key, value, matchType))), flagValue)

  // ==================== OFREP evaluateFlagOFREP tests ====================

  "evaluateFlagOFREP" should "return Unauthorized when API key not found" in {
    val flag    = mkFlag("test-flag")
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagOFREP("unknown-key", "test-flag", ctx, testTelemetry)
    result shouldBe Left(OFREPError.Unauthorized)
  }

  it should "return NotFound when flag key not found" in {
    val flag    = mkFlag("test-flag")
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagOFREP(testApiKey, "nonexistent-flag", ctx, testTelemetry)
    result match {
      case Left(OFREPError.NotFound(failure)) =>
        failure.key shouldBe "nonexistent-flag"
        failure.errorCode shouldBe ErrorCode.FlagNotFound
      case other => fail(s"Expected NotFound, got $other")
    }
  }

  it should "return success with typed boolean value" in {
    val flag    = ReadFlag("bool-flag", FlagValueType.Boolean, "true", Seq.empty, None, true)
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagOFREP(testApiKey, "bool-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.key shouldBe "bool-flag"
        success.value shouldBe Some(Json.fromBoolean(true))
        success.reason shouldBe Reason.Default
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "return success with typed integer value" in {
    val flag    = ReadFlag("int-flag", FlagValueType.Integer, "42", Seq.empty, None, true)
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagOFREP(testApiKey, "int-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.key shouldBe "int-flag"
        success.value shouldBe Some(Json.fromInt(42))
        success.reason shouldBe Reason.Default
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "return success with typed decimal value" in {
    val flag    = ReadFlag("decimal-flag", FlagValueType.Decimal, "3.14", Seq.empty, None, true)
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagOFREP(testApiKey, "decimal-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.key shouldBe "decimal-flag"
        success.value shouldBe Some(Json.fromDoubleOrNull(3.14))
        success.reason shouldBe Reason.Default
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "return success with typed string value" in {
    val flag    = ReadFlag("string-flag", FlagValueType.String, "hello", Seq.empty, None, true)
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagOFREP(testApiKey, "string-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.key shouldBe "string-flag"
        success.value shouldBe Some(Json.fromString("hello"))
        success.reason shouldBe Reason.Default
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "convert EvaluationContext properties to Identity traits" in {
    val rule    = mkRule(MatchType.Equals, "country", "SE", "matched")
    val flag    = mkFlag("test-flag", rules = Seq(rule))
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", Some(Map("country" -> Json.fromString("SE"))))

    val result = service.evaluateFlagOFREP(testApiKey, "test-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.value shouldBe Some(Json.fromString("matched"))
        success.reason shouldBe Reason.TargetingMatch
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "convert JSON number properties to string traits" in {
    val rule    = mkRule(MatchType.NumberGreaterThan, "age", "18", "adult")
    val flag    = mkFlag("age-flag", rules = Seq(rule))
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    // Pass age as JSON number - should be converted to string for trait matching
    val ctx = EvaluationContext("user1", Some(Map("age" -> Json.fromInt(21))))

    val result = service.evaluateFlagOFREP(testApiKey, "age-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.value shouldBe Some(Json.fromString("adult"))
        success.reason shouldBe Reason.TargetingMatch
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "return DISABLED reason for disabled flag with no value (codeDefaultFlag)" in {
    val flag    = mkFlag("disabled-flag", enabled = false)
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagOFREP(testApiKey, "disabled-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.reason shouldBe Reason.Disabled
        success.value shouldBe None // Per OFREP spec, disabled flags omit value (codeDefaultFlag)
        success.variant shouldBe None
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "return SPLIT reason for variant match" in {
    val variants = Variants(Seq(Variant("test", "variant-val", 100)), "user_id")
    val flag     = mkFlag("variant-flag", variants = Some(variants))
    val cache    = cacheWith(Some(mkEnv(Seq(flag))))
    val service  = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx      = EvaluationContext("user1", Some(Map("user_id" -> Json.fromString("test-user"))))

    val result = service.evaluateFlagOFREP(testApiKey, "variant-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.reason shouldBe Reason.Split
        success.variant shouldBe Some("test")
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  // ==================== OFREP evaluateFlagsOFREP (bulk) tests ====================

  "evaluateFlagsOFREP" should "return Unauthorized when API key not found" in {
    val flag    = mkFlag("test-flag")
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagsOFREP("unknown-key", ctx, testTelemetry)
    result shouldBe Left(OFREPError.Unauthorized)
  }

  it should "return all flags evaluated" in {
    val flag1   = ReadFlag("bool-flag", FlagValueType.Boolean, "true", Seq.empty, None, true)
    val flag2   = ReadFlag("int-flag", FlagValueType.Integer, "42", Seq.empty, None, true)
    val cache   = cacheWith(Some(mkEnv(Seq(flag1, flag2))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagsOFREP(testApiKey, ctx, testTelemetry)
    result match {
      case Right(bulk) =>
        bulk.flags should have length 2
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "return empty flags list for environment with no flags" in {
    val cache   = cacheWith(Some(mkEnv(Seq.empty)))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("user1", None)

    val result = service.evaluateFlagsOFREP(testApiKey, ctx, testTelemetry)
    result match {
      case Right(bulk) =>
        bulk.flags shouldBe empty
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  // ==================== Missing targetingKey tests ====================

  "evaluateFlagOFREP without targetingKey" should "return the flag default value" in {
    val flag    = ReadFlag("bool-flag", FlagValueType.Boolean, "true", Seq.empty, None, true)
    val cache   = cacheWith(Some(mkEnv(Seq(flag))))
    val service = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx     = EvaluationContext("", None)

    val result = service.evaluateFlagOFREP(testApiKey, "bool-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.key shouldBe "bool-flag"
        success.value shouldBe Some(Json.fromBoolean(true))
        success.reason shouldBe Reason.Default
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "skip percentage rollout on targetingKey when targetingKey is empty" in {
    val variants = Variants(Seq(Variant("test", "variant-val", 100)), "targetingKey")
    val flag     = mkFlag("variant-flag", variants = Some(variants))
    val cache    = cacheWith(Some(mkEnv(Seq(flag))))
    val service  = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx      = EvaluationContext("", None)

    val result = service.evaluateFlagOFREP(testApiKey, "variant-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        // Should fall through to default since targetingKey is empty
        success.reason shouldBe Reason.Default
      case Left(err) => fail(s"Expected success, got $err")
    }
  }

  it should "still apply percentage rollout on another attribute when targetingKey is empty" in {
    val variants = Variants(Seq(Variant("test", "variant-val", 100)), "user_id")
    val flag     = mkFlag("variant-flag", variants = Some(variants))
    val cache    = cacheWith(Some(mkEnv(Seq(flag))))
    val service  = new FlagService(cache, noopMetrics, onRequest = noopOnRequest)
    val ctx      = EvaluationContext("", Some(Map("user_id" -> Json.fromString("test-user"))))

    val result = service.evaluateFlagOFREP(testApiKey, "variant-flag", ctx, testTelemetry)
    result match {
      case Right(success) =>
        success.reason shouldBe Reason.Split
        success.variant shouldBe Some("test")
      case Left(err) => fail(s"Expected success, got $err")
    }
  }
}
