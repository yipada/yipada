package yipada.admin.auth

import cats.effect.testing.scalatest.AsyncIOSpec
import cats.effect.{IO, Ref}
import io.circe.Json
import org.http4s.circe.*
import org.http4s.client.Client
import org.http4s.{HttpApp, Response, Status, Uri}
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.test.TestSupport

class OidcLoginServiceTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with TestSupport with JwtTestSupport {

  private val idp = "https://test-issuer.example.com"

  private val discoveryDoc = Json.obj(
    "issuer"                 -> Json.fromString(idp),
    "authorization_endpoint" -> Json.fromString(s"$idp/authorize"),
    "token_endpoint"         -> Json.fromString(s"$idp/token"),
    "jwks_uri"               -> Json.fromString(s"$idp/jwks"),
  )

  /** A fake identity provider; `idToken` is what the token endpoint hands out. */
  private def fakeIdp(idToken: Ref[IO, String]): Client[IO] =
    Client.fromHttpApp(HttpApp[IO] { req =>
      def ok(json: Json) = IO.pure(Response[IO](Status.Ok).withEntity(json))
      req.uri.path.renderString match {
        case "/.well-known/openid-configuration" => ok(discoveryDoc)
        case "/jwks"                             => ok(createJwksJson())
        case "/token" => idToken.get.flatMap(t => ok(Json.obj("id_token" -> Json.fromString(t))))
        case _        => IO.pure(Response[IO](Status.NotFound))
      }
    })

  private case class Fixture(service: OidcLoginService[IO], stateService: OAuthStateService[IO], token: Ref[IO, String])

  private def fixture: IO[Fixture] =
    for {
      token <- Ref.of[IO, String]("")
      client       = fakeIdp(token)
      config       = testOidcConfig()
      discovery    = new OidcDiscovery[IO](client, idp)
      validator    = new JwtValidator[IO](client, config, discovery.jwksUri)
      stateService = new OAuthStateService[IO]("test-secret-key-for-oauth-state-12345")
    } yield Fixture(new OidcLoginService[IO](client, config, discovery, validator, stateService), stateService, token)

  private def stateOf(url: String): String =
    Uri.unsafeFromString(url).params.getOrElse("state", fail("no state in url"))

  "begin" should "build an authorization URL with PKCE and nonce" in {
    for {
      f      <- fixture
      result <- f.service.begin
    } yield {
      val params = Uri.unsafeFromString(result._1).params
      result._1 should startWith(s"$idp/authorize")
      params.get("response_type") shouldBe Some("code")
      params.get("client_id") shouldBe Some(testAudience)
      params.get("code_challenge_method") shouldBe Some("S256")
      params.get("code_challenge") should not be empty
      params.get("nonce") should not be empty
      params.get("state") should not be empty
    }
  }

  "complete" should "log the user in when state, binding, code and nonce all check out" in {
    for {
      f       <- fixture
      started <- f.service.begin
      (url, binding) = started
      _ <- f.token.set(
        createJwt("sub-1", "a@example.com", nonce = Some(f.stateService.deriveFromBinding("nonce", binding)))
      )
      result <- f.service.complete("auth-code", stateOf(url), Some(binding))
    } yield {
      result.map(_.externalId) shouldBe Right("sub-1")
      result.map(_.email.value) shouldBe Right("a@example.com")
    }
  }

  it should "reject a callback without the binding cookie (login CSRF)" in {
    for {
      f       <- fixture
      started <- f.service.begin
      _       <- f.token.set(createJwt("sub-1", "a@example.com", nonce = Some("whatever")))
      result  <- f.service.complete("auth-code", stateOf(started._1), None)
    } yield result.isLeft shouldBe true
  }

  it should "reject an ID token with the wrong nonce (token replay)" in {
    for {
      f       <- fixture
      started <- f.service.begin
      _       <- f.token.set(createJwt("sub-1", "a@example.com", nonce = Some("someone-elses-nonce")))
      result  <- f.service.complete("auth-code", stateOf(started._1), Some(started._2))
    } yield result shouldBe Left("ID token nonce mismatch")
  }

  it should "reject an ID token without a nonce" in {
    for {
      f       <- fixture
      started <- f.service.begin
      _       <- f.token.set(createJwt("sub-1", "a@example.com"))
      result  <- f.service.complete("auth-code", stateOf(started._1), Some(started._2))
    } yield result.isLeft shouldBe true
  }
}
