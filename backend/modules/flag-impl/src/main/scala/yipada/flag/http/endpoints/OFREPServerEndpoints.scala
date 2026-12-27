package yipada.flag.http.endpoints

import cats.Monad
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import sttp.tapir.server.ServerEndpoint
import yipada.flag.FlagService
import yipada.flag.http.endpoints.OFREPEndpoints.BulkEvaluationResponse
import yipada.flag.model.{ClientType, SdkTelemetry}

class OFREPServerEndpoints[F[_]: Monad](flagService: FlagService[F]) {

  private val Unknown = "unknown"

  /** Parse telemetry headers into SdkTelemetry model with client type detection */
  private def parseTelemetry(headers: TelemetryHeaders): SdkTelemetry = {
    // Parse OS: "darwin/arm64" -> os = "darwin", arch = "arm64"
    val (os, arch) = headers.os.map { osHeader =>
      osHeader.split("/", 2) match {
        case Array(osName, archName) => (Some(osName), Some(archName))
        case Array(osName)           => (Some(osName), None)
        case _                       => (None, None)
      }
    }.getOrElse((None, None))

    // Parse features: "sse=true,cache=false" -> Map("sse" -> "true", "cache" -> "false")
    val features = headers.features.map { featuresHeader =>
      featuresHeader
        .split(",")
        .flatMap { pair =>
          pair.split("=", 2) match {
            case Array(k, v) => Some(k.trim -> v.trim)
            case _           => None
          }
        }
        .toMap
    }

    headers.sdk match {
      // Native SDK - has X-Yipada-SDK header
      case Some(sdkHeader) =>
        sdkHeader.split("/", 2) match {
          case Array(name, version) =>
            SdkTelemetry(
              sdkName = name,
              sdkVersion = version,
              clientType = ClientType.Native,
              runtimeVersion = headers.runtime,
              os = os,
              arch = arch,
              features = features,
            )
          case _ =>
            // Malformed SDK header, treat as unknown but preserve what we can
            SdkTelemetry(
              sdkName = Unknown,
              sdkVersion = Unknown,
              clientType = ClientType.Unknown,
              runtimeVersion = headers.runtime,
              os = os,
              arch = arch,
              features = features,
            )
        }

      case None =>
        // Unknown client - no X-Yipada-SDK header
        SdkTelemetry(
          sdkName = Unknown,
          sdkVersion = Unknown,
          clientType = ClientType.Unknown,
          runtimeVersion = None,
          os = None,
          arch = None,
          features = None,
        )
    }
  }

  val evaluateFlag: ServerEndpoint[Any, F] =
    OFREPEndpoints.evaluateFlag.serverLogic { case (flagKey, apiKey, telemetryHeaders, req) =>
      val telemetry = parseTelemetry(telemetryHeaders)
      flagService.evaluateFlagOFREP(apiKey, flagKey, req.context, telemetry)
    }

  val evaluateFlags: ServerEndpoint[Any, F] =
    OFREPEndpoints.evaluateFlags.serverLogic { case (apiKey, ifNoneMatch, telemetryHeaders, req) =>
      val telemetry = parseTelemetry(telemetryHeaders)
      // First check if we have a cached ETag that matches
      flagService.getETag(apiKey).flatMap { cachedETag =>
        // If If-None-Match matches the cached ETag, return 304
        val etagMatches = for {
          clientETag <- ifNoneMatch
          serverETag <- cachedETag
        } yield clientETag == serverETag || clientETag == s"\"$serverETag\"" || clientETag == s"W/\"$serverETag\""

        if etagMatches.getOrElse(false) then Monad[F].pure(Right(BulkEvaluationResponse.NotModified))
        else
          // Evaluate flags and return with ETag
          flagService.evaluateFlagsOFREP(apiKey, req.context, telemetry).flatMap {
            case Right(result) =>
              flagService.getETag(apiKey).map { etag =>
                // Use the ETag from cache (which was computed when storing)
                val etagValue = etag.getOrElse("")
                Right(BulkEvaluationResponse.Success(s"\"$etagValue\"", result))
              }
            case Left(error) => Monad[F].pure(Left(error))
          }
      }
    }

  val all: List[ServerEndpoint[Any, F]] = List(evaluateFlag, evaluateFlags)
}

object OFREPServerEndpoints {
  def apply[F[_]: Monad](flagService: FlagService[F]): OFREPServerEndpoints[F] =
    new OFREPServerEndpoints(flagService)
}
