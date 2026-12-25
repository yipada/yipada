package yipada.admin.auth

import cats.effect.{Async, Ref}
import cats.syntax.all.*
import io.circe.{Decoder, Json}
import org.http4s.Uri
import org.http4s.circe.*
import org.http4s.client.Client

/** The parts of the OIDC discovery document this server uses. */
case class OidcDiscoveryDoc(issuer: String, authorizationEndpoint: String, tokenEndpoint: String, jwksUri: String)

object OidcDiscoveryDoc {
  given Decoder[OidcDiscoveryDoc] =
    Decoder.forProduct4("issuer", "authorization_endpoint", "token_endpoint", "jwks_uri")(OidcDiscoveryDoc.apply)
}

/** Fetches and caches `/.well-known/openid-configuration` of the configured issuer. */
class OidcDiscovery[F[_]: Async](httpClient: Client[F], issuerUrl: String) {

  private val url = Uri.unsafeFromString(issuerUrl.stripSuffix("/") + "/.well-known/openid-configuration")

  private val cache: Ref[F, Option[OidcDiscoveryDoc]] = Ref.unsafe[F, Option[OidcDiscoveryDoc]](None)

  val document: F[OidcDiscoveryDoc] =
    cache.get.flatMap {
      case Some(doc) => Async[F].pure(doc)
      case None      => fetch.flatTap(doc => cache.set(Some(doc)))
    }

  val jwksUri: F[String] = document.map(_.jwksUri)

  private def fetch: F[OidcDiscoveryDoc] =
    for {
      json <- httpClient.expect[Json](url)
      doc  <- Async[F].fromEither(
        json.as[OidcDiscoveryDoc].leftMap(e => new RuntimeException(s"Invalid OIDC discovery document: ${e.message}"))
      )
      // The spec requires the document's issuer to equal the configured one (prevents mix-ups between IdPs).
      _ <- Async[F].raiseWhen(doc.issuer.stripSuffix("/") != issuerUrl.stripSuffix("/"))(
        new RuntimeException(s"OIDC issuer mismatch: expected $issuerUrl, discovery document says ${doc.issuer}")
      )
    } yield doc
}
