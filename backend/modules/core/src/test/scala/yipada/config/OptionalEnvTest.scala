package yipada.config

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import ciris.*
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers

class OptionalEnvTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  private val testKey = ConfigKey.env("TEST")

  private def load(value: ConfigValue[Effect, String]): IO[Option[String]] =
    OptionalEnv.nonBlank(value).load[IO]

  "nonBlank" should "treat a blank variable as unset" in {
    for {
      empty  <- load(ConfigValue.loaded(testKey, ""))
      spaces <- load(ConfigValue.loaded(testKey, "  "))
    } yield {
      empty shouldBe None
      spaces shouldBe None
    }
  }

  it should "keep a set variable and leave a missing one unset" in {
    for {
      set     <- load(ConfigValue.loaded(testKey, "smtp.example.com"))
      missing <- load(ConfigValue.missing(testKey))
    } yield {
      set shouldBe Some("smtp.example.com")
      missing shouldBe None
    }
  }
}
