package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers

class OAuthStateServiceTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  private val service = new OAuthStateService[IO]("test-secret-key-for-oauth-state-12345")

  "validateBoundState" should "accept a state with the matching binding and keep the payload" in {
    for {
      generated <- service.generateBoundState(Map("intent" -> "link"))
      (state, binding) = generated
      result <- service.validateBoundState(state, Some(binding))
    } yield result.map(_.get("intent")) shouldBe Some(Some("link"))
  }

  it should "reject a state when the binding cookie is missing (login CSRF)" in {
    for {
      generated <- service.generateBoundState(Map.empty)
      result    <- service.validateBoundState(generated._1, None)
    } yield result shouldBe None
  }

  it should "reject a state when the binding cookie belongs to another flow" in {
    for {
      a      <- service.generateBoundState(Map.empty)
      b      <- service.generateBoundState(Map.empty)
      result <- service.validateBoundState(a._1, Some(b._2))
    } yield result shouldBe None
  }

  it should "reject an unbound state even if a cookie is sent" in {
    for {
      state  <- service.generateState(Map.empty)
      result <- service.validateBoundState(state, Some("anything"))
    } yield result shouldBe None
  }

  it should "reject a tampered state" in {
    for {
      generated <- service.generateBoundState(Map.empty)
      result    <- service.validateBoundState(generated._1 + "x", Some(generated._2))
    } yield result shouldBe None
  }
}
