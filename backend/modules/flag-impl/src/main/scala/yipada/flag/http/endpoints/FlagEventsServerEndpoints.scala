package yipada.flag.http.endpoints

import cats.effect.Temporal
import cats.syntax.all.*
import fs2.Stream
import org.typelevel.log4cats.Logger
import sttp.capabilities.fs2.Fs2Streams
import sttp.model.sse.ServerSentEvent
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.http4s.serverSentEventsBody
import yipada.core.Crypto
import yipada.flag.cache.FlagCache
import yipada.flag.http.endpoints.FlagEventsEndpoints.FlagEventsError
import yipada.flag.http.endpoints.FlagEventsEndpoints.FlagEventsError.*
import yipada.flag.model.{ClientType, Environment, SdkTelemetry}
import yipada.flag.sync.{ApiKeyRotatedEvent, ConfigUpdatedEvent, FlagChangeBroadcaster, FlagEvent, FlagUpdatedEvent}

import scala.concurrent.duration.*

/** SSE metrics callback types */
case class SseMetricsCallbacks[F[_]](
    onConnect: (Environment, String, SdkTelemetry, Option[String]) => F[
      Int
    ],                               // (env, apiKeyPrefix, sdkInfo, ipAddress) => connectionId
    onDisconnect: Int => F[Unit],    // connectionId => unit
    onEvent: Environment => F[Unit], // env => unit (for flag change events)
    onHeartbeat: (Environment, Int) => F[
      Unit
    ], // (env, connectionId) => unit (for heartbeats, also accumulates connection seconds)
)

/** Helper to parse telemetry headers into SdkTelemetry model with client type detection */
private object TelemetryParser {
  private val Unknown = "unknown"

  def parse(headers: TelemetryHeaders): SdkTelemetry = {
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
}

/** SSE server endpoints for real-time flag change notifications */
class FlagEventsServerEndpoints[F[_]: Temporal: Logger](
    broadcaster: FlagChangeBroadcaster[F],
    flagCache: FlagCache[F],
    envLoader: String => F[Option[Environment]],
    metricsCallbacks: SseMetricsCallbacks[F],
    heartbeatInterval: FiniteDuration = 15.seconds, // Shorter interval for faster disconnection detection
) {

  private val logger = Logger[F]

  private def toSseEvent(event: FlagEvent): ServerSentEvent = event match {
    case FlagUpdatedEvent(_, flagKey, timestamp) =>
      ServerSentEvent(
        data = Some(
          io.circe.Json
            .obj(
              "flagKey"   -> io.circe.Json.fromString(flagKey),
              "timestamp" -> io.circe.Json.fromString(timestamp.toString),
            )
            .noSpaces
        ),
        eventType = Some("flag-updated"),
        id = Some(timestamp.toEpochMilli.toString),
      )
    case ConfigUpdatedEvent(_, reason, timestamp) =>
      ServerSentEvent(
        data = Some(
          io.circe.Json
            .obj(
              "reason"    -> io.circe.Json.fromString(reason.toString),
              "timestamp" -> io.circe.Json.fromString(timestamp.toString),
            )
            .noSpaces
        ),
        eventType = Some("config-updated"),
        id = Some(timestamp.toEpochMilli.toString),
      )
    case ApiKeyRotatedEvent(_, validUntil, timestamp) =>
      val validUntilJson = validUntil.map(v => s""""validUntil":"$v",""").getOrElse("")
      ServerSentEvent(
        data = Some(s"""{${validUntilJson}"timestamp":"$timestamp"}"""),
        eventType = Some("api-key-rotated"),
        id = Some(timestamp.toEpochMilli.toString),
      )
  }

  private val heartbeat: ServerSentEvent =
    ServerSentEvent(
      data = Some("{}"),
      eventType = Some("heartbeat"),
    )

  private val connected: ServerSentEvent =
    ServerSentEvent(
      data = Some("{}"),
      eventType = Some("connected"),
    )

  private def getEnvironment(apiKey: String): F[Option[Environment]] = {
    val hashedKey       = Crypto.sha256(apiKey)
    val hashAwareLoader = (_: String) => envLoader(apiKey)
    flagCache.getOrLoadByApiKey(hashedKey, hashAwareLoader)
  }

  private def sseStream(apiKey: String, env: Environment, connectionId: Int): Stream[F, ServerSentEvent] = {
    // Send initial "connected" event immediately to prime the stream and flush buffers
    val initialEvent = Stream.emit(connected)

    // Filter events to only this environment, then merge with heartbeats
    val flagEvents = broadcaster.subscribe
      .filter(_.environmentId == env.id)
      .evalTap(_ => metricsCallbacks.onEvent(env))
      .map(toSseEvent)

    val heartbeats = Stream
      .awakeEvery[F](heartbeatInterval)
      .evalTap(_ => metricsCallbacks.onHeartbeat(env, connectionId))
      // End the stream once the key stops resolving to this environment (revoked, or rotation grace elapsed).
      // The SDK reconnects and is then refused. A failed lookup keeps the stream open.
      .evalMap(_ => getEnvironment(apiKey).map(_.exists(_.id == env.id)).handleError(_ => true))
      .takeWhile(identity)
      .as(heartbeat)

    val eventStream = flagEvents.mergeHaltBoth(heartbeats)

    // Start with connected event, then continue with flag events and heartbeats
    val stream = initialEvent ++ eventStream

    // Add disconnect callback on stream finalization
    stream.onFinalize(
      logger.info(s"SSE client disconnected for environment ${env.id} (connection $connectionId)") >>
        metricsCallbacks.onDisconnect(connectionId)
    )
  }

  private def extractClientIp(xForwardedFor: Option[String]): Option[String] =
    xForwardedFor.flatMap(_.split(",").headOption.map(_.trim)).filter(_.nonEmpty)

  val subscribe: ServerEndpoint[Fs2Streams[F], F] =
    FlagEventsEndpoints.subscribe
      .out(serverSentEventsBody[F])
      .serverLogic { case (maybeApiKey, telemetryHeaders, xForwardedFor) =>
        val sdkTelemetry = TelemetryParser.parse(telemetryHeaders)
        val clientIp     = extractClientIp(xForwardedFor)
        maybeApiKey match {
          case None =>
            logger.warn("SSE connection attempted without API key") >>
              Temporal[F].pure(Left(MissingApiKey: FlagEventsError))
          case Some(apiKey) =>
            getEnvironment(apiKey).flatMap {
              case Some(env) =>
                val apiKeyPrefix = apiKey.take(12)
                for {
                  connectionId <- metricsCallbacks.onConnect(env, apiKeyPrefix, sdkTelemetry, clientIp)
                  _            <- logger.info(
                    s"SSE client connected for environment ${env.id} (API key: ${apiKeyPrefix}..., SDK: ${sdkTelemetry.sdkName}/${sdkTelemetry.sdkVersion}, IP: ${clientIp.getOrElse("unknown")}, connection $connectionId)"
                  )
                } yield Right(sseStream(apiKey, env, connectionId))
              case None =>
                logger.warn(s"Invalid API key attempted SSE connection: ${apiKey.take(8)}...") >>
                  Temporal[F].pure(Left(InvalidApiKey: FlagEventsError))
            }
        }
      }

  val all: List[ServerEndpoint[Fs2Streams[F], F]] = List(subscribe)
}

object FlagEventsServerEndpoints {
  def apply[F[_]: Temporal: Logger](
      broadcaster: FlagChangeBroadcaster[F],
      flagCache: FlagCache[F],
      envLoader: String => F[Option[Environment]],
      metricsCallbacks: SseMetricsCallbacks[F],
      heartbeatInterval: FiniteDuration = 15.seconds,
  ): FlagEventsServerEndpoints[F] =
    new FlagEventsServerEndpoints[F](broadcaster, flagCache, envLoader, metricsCallbacks, heartbeatInterval)
}
