package yipada.http

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.{Header, Headers, HttpApp, Method, Request, Response, Status, Uri}
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.ci.CIString

class SecurityHardeningTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  private val okApp: HttpApp[IO] = HttpApp[IO](_ => IO.pure(Response[IO](Status.Ok)))

  "RateLimitMiddleware" should "rate limit flag routes by X-API-Key before IP" in {
    val program = RateLimiter.create[IO](1.0, 0.0).use { limiter =>
      val middleware = RateLimitMiddleware[IO](limiter, limiter)
      val app        = middleware(okApp)

      val req1 = Request[IO](method = Method.POST, uri = Uri.unsafeFromString("/ofrep/v1/evaluate/flags"))
        .putHeaders(
          Header.Raw(CIString("X-API-Key"), "shared-key"),
          Header.Raw(CIString("X-Forwarded-For"), "1.1.1.1"),
        )

      val req2 = Request[IO](method = Method.POST, uri = Uri.unsafeFromString("/ofrep/v1/evaluate/flags"))
        .putHeaders(
          Header.Raw(CIString("X-API-Key"), "shared-key"),
          Header.Raw(CIString("X-Forwarded-For"), "2.2.2.2"),
        )

      for {
        resp1 <- app(req1)
        resp2 <- app(req2)
      } yield (resp1.status, resp2.status)
    }

    program.asserting { case (firstStatus, secondStatus) =>
      firstStatus shouldBe Status.Ok
      secondStatus shouldBe Status.TooManyRequests
    }
  }

  "SensitiveHeaders" should "redact secrets while preserving non-sensitive headers" in {
    val headers = Headers(
      Header.Raw(CIString("Authorization"), "Bearer abc"),
      Header.Raw(CIString("X-API-Key"), "secret"),
      Header.Raw(CIString("X-Trace-Id"), "trace-123"),
    )

    val sanitized = SensitiveHeaders.sanitize(headers)

    val authValue = sanitized.collectFirst { case (k, v) if k.equalsIgnoreCase("Authorization") => v }
    val apiValue  = sanitized.collectFirst { case (k, v) if k.equalsIgnoreCase("X-API-Key") => v }
    val traceVal  = sanitized.collectFirst { case (k, v) if k.equalsIgnoreCase("X-Trace-Id") => v }

    authValue shouldBe Some("[REDACTED]")
    apiValue shouldBe Some("[REDACTED]")
    traceVal shouldBe Some("trace-123")
  }
}
