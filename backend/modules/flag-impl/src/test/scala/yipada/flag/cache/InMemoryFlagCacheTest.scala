package yipada.flag.cache

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalatest.OptionValues
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.core.model.FlagValueType
import yipada.flag.model.{Environment, Flag}

class InMemoryFlagCacheTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with OptionValues {

  // API keys are now stored in clear text (no hashing)
  private val testApiKey      = "test-api-key-12345"
  private val testEnvName     = "Development"
  private val testProjectName = "test-project"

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
    projectName = testProjectName,
    name = testEnvName,
    apiKeys = Seq(testApiKey), // Clear text API key
    flags = Seq(testFlag),
    segments = Seq.empty,
  )

  // ==================== storeAll / getEnvironmentByApiKey tests ====================

  "InMemoryFlagCache" should "store and retrieve environment by API key" in {
    for {
      cache  <- InMemoryFlagCache.create[IO]
      _      <- cache.storeAll(List(testEnvironment))
      result <- cache.getEnvironmentByApiKey(testApiKey)
    } yield {
      result shouldBe defined
      result.value.name shouldBe testEnvName
      result.value.projectName shouldBe testProjectName
      result.value.flags should have length 1
    }
  }

  it should "return None for unknown API key" in {
    for {
      cache  <- InMemoryFlagCache.create[IO]
      _      <- cache.storeAll(List(testEnvironment))
      result <- cache.getEnvironmentByApiKey("unknown-api-key")
    } yield result shouldBe None
  }

  it should "return None when cache is empty" in {
    for {
      cache  <- InMemoryFlagCache.create[IO]
      result <- cache.getEnvironmentByApiKey(testApiKey)
    } yield result shouldBe None
  }

  it should "do direct API key lookup (no hashing)" in {
    // API keys are now stored in clear text, so lookup is direct
    for {
      cache  <- InMemoryFlagCache.create[IO]
      _      <- cache.storeAll(List(testEnvironment))
      result <- cache.getEnvironmentByApiKey(testApiKey)
    } yield result shouldBe defined
  }

  it should "handle multiple environments" in {
    val apiKey2 = "another-api-key"
    val env2    = Environment(
      id = 2,
      projectId = 2,
      organizationId = 1,
      projectName = "project-2",
      name = "Production",
      apiKeys = Seq(apiKey2),
      flags = Seq.empty,
      segments = Seq.empty,
    )

    for {
      cache   <- InMemoryFlagCache.create[IO]
      _       <- cache.storeAll(List(testEnvironment, env2))
      result1 <- cache.getEnvironmentByApiKey(testApiKey)
      result2 <- cache.getEnvironmentByApiKey(apiKey2)
    } yield {
      result1 shouldBe defined
      result1.value.name shouldBe testEnvName
      result2 shouldBe defined
      result2.value.name shouldBe "Production"
    }
  }

  it should "handle environment with multiple API keys" in {
    val apiKey2        = "second-api-key"
    val envWithTwoKeys = testEnvironment.copy(
      apiKeys = Seq(testApiKey, apiKey2)
    )

    for {
      cache   <- InMemoryFlagCache.create[IO]
      _       <- cache.storeAll(List(envWithTwoKeys))
      result1 <- cache.getEnvironmentByApiKey(testApiKey)
      result2 <- cache.getEnvironmentByApiKey(apiKey2)
    } yield {
      result1 shouldBe defined
      result1.value.name shouldBe testEnvName
      result2 shouldBe defined
      result2.value.name shouldBe testEnvName
    }
  }

  // ==================== clear tests ====================

  it should "clear all data" in {
    for {
      cache       <- InMemoryFlagCache.create[IO]
      _           <- cache.storeAll(List(testEnvironment))
      beforeClear <- cache.getEnvironmentByApiKey(testApiKey)
      _           <- cache.clear
      afterClear  <- cache.getEnvironmentByApiKey(testApiKey)
    } yield {
      beforeClear shouldBe defined
      afterClear shouldBe None
    }
  }

  // ==================== storeAll overwrites tests ====================

  it should "overwrite existing data on storeAll" in {
    val updatedEnv = testEnvironment.copy(
      flags = Seq(testFlag.copy(defaultValue = "true"))
    )

    for {
      cache  <- InMemoryFlagCache.create[IO]
      _      <- cache.storeAll(List(testEnvironment))
      before <- cache.getEnvironmentByApiKey(testApiKey)
      _      <- cache.storeAll(List(updatedEnv))
      after  <- cache.getEnvironmentByApiKey(testApiKey)
    } yield {
      before.value.flags.head.defaultValue shouldBe "false"
      after.value.flags.head.defaultValue shouldBe "true"
    }
  }
}
