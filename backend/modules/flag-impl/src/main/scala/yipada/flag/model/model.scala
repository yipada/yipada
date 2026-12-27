package yipada.flag.model

import yipada.core.model.{FlagValueType, MatchCondition, SegmentRule, Variants}

/** Internal identity representation for flag evaluation */
case class Identity(
    id: String,
    traits: Map[String, String],
)

enum FlagRuleCondition {
  case Conditions(conditions: Seq[MatchCondition])
  case Segment(segmentId: Int)
}

case class FlagRule(
    condition: FlagRuleCondition,
    flagValue: String,
)

case class Flag(
    key: String,
    valueType: FlagValueType,
    defaultValue: String,
    rules: Seq[FlagRule],
    variants: Option[Variants] = None,
    enabled: Boolean = true,
)

case class Segment(
    id: Int,
    rules: Seq[SegmentRule],
)

case class Environment(
    id: Int,
    projectId: Int,
    organizationId: Int,
    projectName: String,
    name: String,
    apiKeys: Seq[String],
    flags: Seq[Flag],
    segments: Seq[Segment] = Seq.empty,
)

/** Client type classification for SDK telemetry */
enum ClientType(val value: String) {
  case Native      extends ClientType("native")      // Has X-Yipada-SDK header
  case OpenFeature extends ClientType("openfeature") // User-Agent contains "openfeature"
  case Unknown     extends ClientType("unknown")     // No identifying headers
}

/** SDK telemetry data extracted from request headers */
case class SdkTelemetry(
    sdkName: String,
    sdkVersion: String,
    clientType: ClientType,
    runtimeVersion: Option[String] = None,
    os: Option[String] = None,
    arch: Option[String] = None,
    features: Option[Map[String, String]] = None,
)

/** Aggregated SDK telemetry record stored in database */
case class SdkTelemetryRecord(
    projectId: Int,
    sdkName: String,
    sdkVersion: String,
    clientType: String,
    runtimeVersion: Option[String],
    os: Option[String],
    arch: Option[String],
    features: Option[Map[String, String]],
    firstSeenAt: java.time.Instant,
    lastSeenAt: java.time.Instant,
    requestCount: Long,
)

// =============================================================================
// USAGE METRICS MODELS
// =============================================================================

/** Active SSE connection */
case class SseConnection(
    id: Int,
    environmentId: Int,
    apiKeyPrefix: String,
    sdkName: Option[String],
    sdkVersion: Option[String],
    connectedAt: java.time.Instant,
    ipAddress: Option[String],
)

/** Hourly usage metrics for an environment */
case class UsageMetrics(
    orgId: Int,
    projectId: Int,
    envId: Int,
    bucketStart: java.time.Instant,
    requestCount: Long,
    singleFlagRequests: Long,
    bulkFlagRequests: Long,
    completedSseSessions: Int,
    sseConnectionSeconds: Long,
    sseEventsSent: Long,
    sseHeartbeatsSent: Long,
)

/** Monthly usage summary for an organization */
case class MonthlyUsage(
    orgId: Int,
    yearMonth: String,
    totalRequests: Long,
    totalCompletedSseSessions: Long,
    totalSseConnectionHours: BigDecimal,
    totalSseEvents: Long,
)
