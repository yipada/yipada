package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import org.http4s.ResponseCookie
import org.typelevel.log4cats.Logger
import sttp.model.headers.{Cookie, CookieValueWithMeta}
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{OidcConfig, OidcLoginService, OidcProvisioning, RefreshTokenService}
import yipada.admin.http.endpoints.OidcEndpoints

import java.net.URLEncoder

class OidcServerEndpoints[F[_]: Async: Logger](
    config: OidcConfig,
    loginService: OidcLoginService[F],
    provisioning: OidcProvisioning[F],
    refreshTokenService: RefreshTokenService[F],
    bindingCookie: String => ResponseCookie,
) {

  private val logger = Logger[F]

  private def toCookieValueWithMeta(cookie: ResponseCookie): CookieValueWithMeta =
    CookieValueWithMeta.unsafeApply(
      value = cookie.content,
      expires = None,
      maxAge = cookie.maxAge,
      domain = cookie.domain,
      path = cookie.path,
      secure = cookie.secure,
      httpOnly = cookie.httpOnly,
      sameSite = cookie.sameSite.map {
        case org.http4s.SameSite.Strict => Cookie.SameSite.Strict
        case org.http4s.SameSite.Lax    => Cookie.SameSite.Lax
        case org.http4s.SameSite.None   => Cookie.SameSite.None
      },
      otherDirectives = Map.empty,
    )

  /** An empty refresh cookie: redirect-only responses must not leave a stale session behind. */
  private val emptyCookie: CookieValueWithMeta =
    CookieValueWithMeta.unsafeApply(value = "", maxAge = Some(0))

  private def errorRedirect(message: String): (CookieValueWithMeta, String) =
    (emptyCookie, s"${config.frontendUrl}/auth/callback?error=${URLEncoder.encode(message, "UTF-8")}")

  val login: ServerEndpoint[Any, F] =
    OidcEndpoints.login.serverLogic { _ =>
      loginService.begin.map { case (url, binding) =>
        Right((toCookieValueWithMeta(bindingCookie(binding)), url))
      }
    }

  val callback: ServerEndpoint[Any, F] =
    OidcEndpoints.callback.serverLogic { case (code, state, error, binding) =>
      val failure = errorRedirect("Something went wrong during sign in. Please try again.")
      (error, code, state) match {
        case (Some(err), _, _) =>
          logger.warn(s"OIDC provider returned an error: $err") >> Async[F].pure(Right(failure))
        case (None, Some(c), Some(s)) =>
          (for {
            result  <- loginService.complete(c, s, binding)
            outcome <- result match {
              case Left(reason) => logger.warn(s"OIDC login rejected: $reason").as(Right(failure))
              case Right(user)  =>
                for {
                  userId        <- provisioning.provision(user)
                  refreshCookie <- refreshTokenService.createToken(userId)
                  _             <- logger.info(s"OIDC login successful for user $userId")
                } yield Right((toCookieValueWithMeta(refreshCookie), s"${config.frontendUrl}/auth/callback"))
            }
          } yield outcome).handleErrorWith { e =>
            logger.error(e)("OIDC callback failed").as(Right(failure))
          }
        case _ => Async[F].pure(Right(failure))
      }
    }

  val all: List[ServerEndpoint[Any, F]] = List(login, callback)
}
