package yipada.http

import cats.data.Kleisli
import cats.effect.Temporal
import cats.syntax.all.*
import org.http4s.*
import org.http4s.headers.`Retry-After`
import org.typelevel.ci.CIString
import yipada.core.Crypto

object RateLimitMiddleware {

  private val flagPathPrefixes   = List("/ofrep/", "/api/v1/flags/")
  private val rateLimitLimit     = CIString("X-RateLimit-Limit")
  private val rateLimitRemaining = CIString("X-RateLimit-Remaining")
  private val rateLimitReset     = CIString("X-RateLimit-Reset")
  private val xApiKeyHeader      = CIString("X-API-Key")
  private val authorization      = CIString("Authorization")
  private val xForwardedFor      = CIString("X-Forwarded-For")
  private val maxKeyLength       = 256

  def apply[F[_]: Temporal](
      flagLimiter: RateLimiter[F],
      adminLimiter: RateLimiter[F],
  ): HttpApp[F] => HttpApp[F] = { http =>
    Kleisli { req =>
      val path        = req.uri.path.renderString
      val isFlagRoute = flagPathPrefixes.exists(path.startsWith)

      val (limiter, key) = if (isFlagRoute) {
        val apiKey = req.headers
          .get(xApiKeyHeader)
          // Backward compatibility for clients still using Authorization.
          .orElse(req.headers.get(authorization))
          .map(h => normalizeKey(h.head.value))
          .getOrElse(extractIp(req))
        (flagLimiter, apiKey)
      } else {
        (adminLimiter, extractIp(req))
      }

      limiter.allow(key).flatMap { result =>
        if (!result.allowed) tooManyRequests[F](result)
        else http(req).map(addRateLimitHeaders(_, result))
      }
    }
  }

  private def addRateLimitHeaders[F[_]](resp: Response[F], result: RateLimiter.Result): Response[F] =
    resp.putHeaders(
      Header.Raw(rateLimitLimit, result.limit.toInt.toString),
      Header.Raw(rateLimitRemaining, result.remaining.toInt.toString),
      Header.Raw(rateLimitReset, math.ceil((result.limit - result.remaining) / result.refillRate).toInt.toString),
    )

  private def extractIp[F[_]](req: Request[F]): String =
    req.headers
      .get(xForwardedFor)
      // The last entry is the one appended by the nearest proxy; earlier entries are client-supplied.
      .map(_.toList.flatMap(_.value.split(",")).lastOption.map(_.trim).getOrElse(""))
      .filter(_.nonEmpty)
      .orElse(req.remoteAddr.map(_.toUriString))
      .map(v => normalizeKey(s"ip:$v"))
      .getOrElse(normalizeKey("unknown"))

  // Hash limiter keys to avoid storing raw secrets and cap unbounded header input.
  private def normalizeKey(value: String): String =
    Crypto.sha256(value.trim.take(maxKeyLength))

  private def tooManyRequests[F[_]: Temporal](result: RateLimiter.Result): F[Response[F]] =
    Temporal[F].pure(
      Response[F](Status.TooManyRequests)
        .putHeaders(
          `Retry-After`.unsafeFromLong(math.max(1L, result.resetSeconds.toLong)),
          Header.Raw(rateLimitLimit, result.limit.toInt.toString),
          Header.Raw(rateLimitRemaining, "0"),
          Header.Raw(rateLimitReset, math.max(1, result.resetSeconds.toInt).toString),
        )
        .withEntity("""{"error":"Rate limit exceeded"}""")
    )
}
