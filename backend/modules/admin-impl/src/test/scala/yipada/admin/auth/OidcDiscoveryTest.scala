package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.Json
import org.http4s.circe.*
import org.http4s.client.Client
import org.http4s.{HttpApp, Response, Status}
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers

class OidcDiscoveryTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  private def clientReturning(json: Json): Client[IO] =
    Client.fromHttpApp(HttpApp[IO](_ => IO.pure(Response[IO](Status.Ok).withEntity(json))))

  private def doc(issuer: String) = Json.obj(
    "issuer"                 -> Json.fromString(issuer),
    "authorization_endpoint" -> Json.fromString("https://idp.example.com/auth"),
    "token_endpoint"         -> Json.fromString("https://idp.example.com/token"),
    "jwks_uri"               -> Json.fromString("https://idp.example.com/keys"),
  )

  "OidcDiscovery" should "read the endpoints from the discovery document" in {
    val discovery = new OidcDiscovery[IO](clientReturning(doc("https://idp.example.com")), "https://idp.example.com")
    discovery.document.asserting { d =>
      d.authorizationEndpoint shouldBe "https://idp.example.com/auth"
      d.tokenEndpoint shouldBe "https://idp.example.com/token"
      d.jwksUri shouldBe "https://idp.example.com/keys"
    }
  }

  it should "accept a trailing slash difference in the issuer" in {
    val discovery = new OidcDiscovery[IO](clientReturning(doc("https://idp.example.com/")), "https://idp.example.com")
    discovery.jwksUri.asserting(_ shouldBe "https://idp.example.com/keys")
  }

  it should "reject a document whose issuer does not match" in {
    val discovery = new OidcDiscovery[IO](clientReturning(doc("https://evil.example.com")), "https://idp.example.com")
    discovery.document.attempt.asserting(_.isLeft shouldBe true)
  }
}
