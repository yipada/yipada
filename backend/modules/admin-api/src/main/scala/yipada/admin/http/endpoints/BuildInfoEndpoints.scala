package yipada.admin.http.endpoints

import io.circe.Codec
import io.circe.generic.semiauto.deriveCodec
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.endpoints.BaseEndpoints.*

/** Build information endpoints (version and build time) for system admins. */
object BuildInfoEndpoints {

  /** Release version, "dev" if it isn't a release, and build time. */
  case class VersionResponse(version: String, buildTime: Option[String])

  object VersionResponse {
    given Codec[VersionResponse] = deriveCodec
  }

  /** Get the running backend's version and build time. Requires system admin role. */
  val getVersion: Endpoint[String, Unit, ErrorResponse, VersionResponse, Any] =
    secureEndpoint.get
      .in("api" / "v1" / "version")
      .out(jsonBody[VersionResponse])
      .tag("System Administration")
      .summary("Get backend version and build time")
      .description(
        "Returns the release version (`dev` if it isn't a release) and build time. Requires system admin role."
      )

  val all = List(getVersion)
}
