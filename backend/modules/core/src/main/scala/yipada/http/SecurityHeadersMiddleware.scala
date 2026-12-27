package yipada.http

import cats.data.Kleisli
import cats.effect.Sync
import cats.syntax.all.*
import org.http4s.HttpApp
import org.http4s.headers.`Strict-Transport-Security`
import org.typelevel.ci.CIString

import scala.concurrent.duration.*

object SecurityHeadersMiddleware {
  def apply[F[_]: Sync](http: HttpApp[F]): HttpApp[F] =
    Kleisli { req =>
      http(req).map { response =>
        response.putHeaders(
          `Strict-Transport-Security`.unsafeFromDuration(365.days, includeSubDomains = true),
          org.http4s.Header.Raw(CIString("X-Content-Type-Options"), "nosniff"),
          org.http4s.Header.Raw(CIString("X-Frame-Options"), "DENY"),
          org.http4s.Header.Raw(CIString("Referrer-Policy"), "strict-origin-when-cross-origin"),
          org.http4s.Header.Raw(CIString("Permissions-Policy"), "camera=(), microphone=(), geolocation=()"),
        )
      }
    }
}
