package yipada.flag.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*

/** SSE endpoint definitions for real-time flag change notifications */
object FlagEventsEndpoints {

  sealed trait FlagEventsError
  object FlagEventsError {
    case object MissingApiKey extends FlagEventsError
    case object InvalidApiKey extends FlagEventsError
  }

  import FlagEventsError.*

  private val errorOutput: EndpointOutput[FlagEventsError] =
    oneOf[FlagEventsError](
      oneOfVariant(
        StatusCode.BadRequest,
        stringBody
          .description("Missing X-API-Key header. The API key must be provided to establish an SSE connection.")
          .map[MissingApiKey.type](_ => MissingApiKey)(_ => "Missing X-API-Key header"),
      ),
      oneOfVariant(
        StatusCode.Forbidden,
        stringBody
          .description("Invalid or revoked API key. Verify that the API key is correct and has not been revoked.")
          .map[InvalidApiKey.type](_ => InvalidApiKey)(_ => "Invalid API key"),
      ),
    )

  /**
   * Subscribe to flag change events via Server-Sent Events.
   *
   * Note: The actual output type (SSE stream) is added in the server implementation
   * since it requires http4s-specific capabilities.
   */
  val subscribe: PublicEndpoint[(Option[String], TelemetryHeaders, Option[String]), FlagEventsError, Unit, Any] =
    endpoint.get
      .tag("Flag Events")
      .in("api" / "v1" / "flags" / "events")
      .in(
        header[Option[String]]("X-API-Key")
          .description("Environment API key for authentication. Required for establishing the SSE connection.")
      )
      .in(telemetryHeaders)
      .in(
        header[Option[String]]("X-Forwarded-For")
          .description("Client IP address (set by reverse proxy)")
      )
      .out(sttp.tapir.header("X-Accel-Buffering", "no"))
      .out(sttp.tapir.header("Cache-Control", "no-cache, no-transform"))
      .out(sttp.tapir.header("Connection", "keep-alive"))
      .errorOut(errorOutput)
      .summary("Subscribe to flag change events")
      .description(
        """Server-Sent Events (SSE) endpoint for real-time flag change notifications.
          |
          |## Overview
          |
          |This endpoint establishes a long-lived SSE connection that streams flag change events
          |in real-time. Use this to keep your application's flag values synchronized without polling.
          |
          |## Connection Behavior
          |
          |- **Long-lived connection**: The connection remains open indefinitely until closed by the client
          |- **Automatic filtering**: Events are filtered to only include changes for the environment associated with your API key
          |- **Heartbeat**: A heartbeat event is sent every 15 seconds to keep the connection alive and detect stale connections
          |
          |## Event Types
          |
          |### `flag-updated` Event
          |
          |Sent when a single flag is created, updated, or deleted.
          |
          |```
          |event: flag-updated
          |data: {"flagKey":"my-feature","timestamp":"2024-01-21T10:30:45.123Z"}
          |id: 1705844445123
          |```
          |
          || Field | Type | Description |
          ||-------|------|-------------|
          || `flagKey` | string | The key of the flag that changed. |
          || `timestamp` | string | ISO 8601 timestamp of when the change occurred. |
          || `id` | string | Event ID in epoch milliseconds. Use for client-side ordering and deduplication. |
          |
          |### `config-updated` Event
          |
          |Sent when configuration changed that may affect multiple flags. Clients should re-evaluate all flags.
          |
          |```
          |event: config-updated
          |data: {"reason":"segment-modified","timestamp":"2024-01-21T10:30:45.123Z"}
          |id: 1705844445123
          |```
          |
          || Field | Type | Description |
          ||-------|------|-------------|
          || `reason` | string | Why the configuration update occurred. |
          || `timestamp` | string | ISO 8601 timestamp of when the change occurred. |
          || `id` | string | Event ID in epoch milliseconds. Use for client-side ordering and deduplication. |
          |
          |**Possible `reason` values:**
          |- `segment-modified` - A segment rule was created, updated, or deleted
          |- `api-key-rotated` - API key was regenerated
          |
          |### `heartbeat` Event
          |
          |Sent every 15 seconds to keep the connection alive.
          |
          |```
          |event: heartbeat
          |data: {}
          |```
          |
          |No action required from clients. This event helps detect stale connections and prevents proxy timeouts.
          |
          |## curl (Testing)
          |
          |```bash
          |curl -N -H "X-API-Key: your-api-key" \
          |  https://your-server/api/v1/flags/events
          |```
          |""".stripMargin
      )

  val all: List[AnyEndpoint] = List(subscribe)
}
