package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.model.headers.CookieValueWithMeta
import sttp.tapir.*
import yipada.admin.http.endpoints.BaseEndpoints.*

/** OIDC login endpoint definitions (authorization code flow, run by the backend). */
object OidcEndpoints {
  private val oidcBase = endpoint.in("api" / "v1" / "auth" / "oidc").tag("OIDC")

  /** Short-lived httpOnly cookie binding the login state to the browser that started the flow. */
  val bindingCookieName = "oidc_binding"

  /** Starts the login: redirects the browser to the identity provider. */
  val login: Endpoint[Unit, Unit, ErrorResponse, (CookieValueWithMeta, String), Any] =
    oidcBase.get
      .in("login")
      .out(statusCode(StatusCode.Found))
      .out(setCookie(bindingCookieName))
      .out(header[String]("Location"))
      .errorOut(errorOutput)
      .summary("Start OIDC login")
      .description("Redirects to the configured identity provider's authorization page.")

  /** The identity provider redirects back here. Issues the session cookie and redirects to the dashboard. */
  val callback: Endpoint[
    Unit,
    (Option[String], Option[String], Option[String], Option[String]),
    ErrorResponse,
    (CookieValueWithMeta, String),
    Any,
  ] =
    oidcBase.get
      .in("callback")
      .in(query[Option[String]]("code"))
      .in(query[Option[String]]("state"))
      .in(query[Option[String]]("error"))
      .in(cookie[Option[String]](bindingCookieName))
      .out(statusCode(StatusCode.Found))
      .out(setCookie("refresh_token"))
      .out(header[String]("Location"))
      .errorOut(errorOutput)
      .summary("OIDC login callback")
      .description("Completes the OIDC login, issues the refresh cookie and redirects to the dashboard.")

  val all: List[AnyEndpoint] = List(login, callback)
}
