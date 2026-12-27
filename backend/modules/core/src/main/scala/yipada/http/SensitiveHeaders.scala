package yipada.http

import org.http4s.Headers
import org.typelevel.ci.CIString

object SensitiveHeaders {
  private val redactedValue = "[REDACTED]"

  // Centralized list used by both request logging and Sentry request context.
  private val sensitiveHeaderNames: Set[CIString] = Set(
    CIString("Authorization"),
    CIString("Proxy-Authorization"),
    CIString("Cookie"),
    CIString("Set-Cookie"),
    CIString("X-API-Key"),
  )

  def isSensitive(name: CIString): Boolean =
    sensitiveHeaderNames.contains(name)

  def sanitize(headers: Headers): Map[String, String] =
    headers.headers.map { header =>
      val value =
        if isSensitive(header.name) then redactedValue
        else header.value
      header.name.toString -> value
    }.toMap
}
