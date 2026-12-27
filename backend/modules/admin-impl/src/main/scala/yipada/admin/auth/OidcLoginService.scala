package yipada.admin.auth

import cats.effect.Async
import cats.syntax.all.*
import io.circe.Json
import org.http4s.*
import org.http4s.Method.POST
import org.http4s.circe.*
import org.http4s.client.Client

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

/**
 * OIDC authorization code flow with PKCE, run by the backend.
 *
 * The browser-bound state (see [[OAuthStateService.generateBoundState]]) protects against login CSRF. The PKCE verifier
 * and the nonce are derived from the binding cookie value, so they never appear in a URL.
 */
class OidcLoginService[F[_]: Async](
    httpClient: Client[F],
    config: OidcConfig,
    discovery: OidcDiscovery[F],
    validator: JwtValidator[F],
    stateService: OAuthStateService[F],
) {

  /** Returns the IdP authorization URL and the binding value to set in a cookie. */
  def begin: F[(String, String)] =
    for {
      generated <- stateService.generateBoundState(Map.empty)
      (state, binding) = generated
      doc <- discovery.document
      verifier  = stateService.deriveFromBinding("pkce", binding)
      nonce     = stateService.deriveFromBinding("nonce", binding)
      challenge = Base64.getUrlEncoder.withoutPadding.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))
      )
      uri <- Async[F].fromEither(
        Uri.fromString(doc.authorizationEndpoint).leftMap(e => new RuntimeException(e.message))
      )
    } yield {
      val url = uri
        .withQueryParam("response_type", "code")
        .withQueryParam("client_id", config.clientId)
        .withQueryParam("redirect_uri", config.redirectUrl)
        .withQueryParam("scope", config.scopes)
        .withQueryParam("state", state)
        .withQueryParam("nonce", nonce)
        .withQueryParam("code_challenge", challenge)
        .withQueryParam("code_challenge_method", "S256")
      (url.renderString, binding)
    }

  /** Completes the login: checks state and binding, exchanges the code, validates the ID token and its nonce. */
  def complete(code: String, state: String, binding: Option[String]): F[Either[String, OidcUser]] =
    stateService.validateBoundState(state, binding).flatMap {
      case None                       => Async[F].pure(Left("Invalid or expired login state"))
      case Some(_) if binding.isEmpty => Async[F].pure(Left("Invalid or expired login state"))
      case Some(_)                    =>
        val bindingValue = binding.getOrElse("")
        (for {
          doc     <- discovery.document
          idToken <- exchangeCode(doc.tokenEndpoint, code, stateService.deriveFromBinding("pkce", bindingValue))
          result  <- validator.validate(idToken)
        } yield result.leftMap(_.message).flatMap { user =>
          val expectedNonce = stateService.deriveFromBinding("nonce", bindingValue)
          Either.cond(user.nonce.contains(expectedNonce), user, "ID token nonce mismatch")
        }).handleError(e => Left(s"OIDC login failed: ${e.getMessage}"))
    }

  private def exchangeCode(tokenEndpoint: String, code: String, verifier: String): F[String] =
    for {
      uri <- Async[F].fromEither(Uri.fromString(tokenEndpoint).leftMap(e => new RuntimeException(e.message)))
      request = Request[F](POST, uri)
        .withEntity(
          UrlForm(
            "grant_type"    -> "authorization_code",
            "code"          -> code,
            "redirect_uri"  -> config.redirectUrl,
            "client_id"     -> config.clientId,
            "client_secret" -> config.clientSecret,
            "code_verifier" -> verifier,
          )
        )
        .putHeaders(Header.Raw(org.typelevel.ci.CIString("Accept"), "application/json"))
      json <- httpClient.run(request).use { response =>
        if response.status.isSuccess then response.as[Json]
        else Async[F].raiseError[Json](new RuntimeException(s"Token endpoint returned ${response.status.code}"))
      }
      idToken <- Async[F].fromEither(
        json.hcursor.get[String]("id_token").leftMap(_ => new RuntimeException("Token response has no id_token"))
      )
    } yield idToken
}
