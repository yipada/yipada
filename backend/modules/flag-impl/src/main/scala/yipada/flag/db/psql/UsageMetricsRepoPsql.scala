package yipada.flag.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import yipada.db.DoobieOps
import yipada.flag.db.UsageMetricsRepo
import yipada.flag.model.{MonthlyUsage, SdkTelemetry, SseConnection}

import java.time.{Instant, YearMonth, ZoneOffset}

class UsageMetricsRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends UsageMetricsRepo[ConnectionIO]
    with DoobieOps {

  private def toHourBucket(instant: Instant): Instant =
    instant.atZone(ZoneOffset.UTC).withMinute(0).withSecond(0).withNano(0).toInstant

  override def recordRequest(envId: Int, projectId: Int, orgId: Int, isBulk: Boolean): ConnectionIO[Unit] =
    if isBulk then recordRequests(envId, projectId, orgId, singleCount = 0L, bulkCount = 1L)
    else recordRequests(envId, projectId, orgId, singleCount = 1L, bulkCount = 0L)

  override def recordRequests(
      envId: Int,
      projectId: Int,
      orgId: Int,
      singleCount: Long,
      bulkCount: Long,
  ): ConnectionIO[Unit] = {
    val requestCount = singleCount + bulkCount
    if requestCount <= 0 then org.typelevel.doobie.free.connection.pure(())
    else
      clock.realTimeInstant.flatMap { now =>
        val bucket = toHourBucket(now)

        sql"""
          INSERT INTO sdk_usage_metrics (organization_id, project_id, environment_id, bucket_start,
                                     request_count, single_flag_requests, bulk_flag_requests)
          VALUES ($orgId, $projectId, $envId, $bucket, $requestCount, $singleCount, $bulkCount)
          ON CONFLICT (organization_id, project_id, environment_id, bucket_start)
          DO UPDATE SET
            request_count = sdk_usage_metrics.request_count + $requestCount,
            single_flag_requests = sdk_usage_metrics.single_flag_requests + $singleCount,
            bulk_flag_requests = sdk_usage_metrics.bulk_flag_requests + $bulkCount,
            updated_at = now()
        """.update.run.void
      }
  }

  override def recordSseConnect(
      envId: Int,
      apiKeyPrefix: String,
      sdkInfo: SdkTelemetry,
      ipAddress: Option[String],
  ): ConnectionIO[Int] = {
    val sdkName    = sdkInfo.sdkName
    val sdkVersion = sdkInfo.sdkVersion

    sql"""
      INSERT INTO sdk_sse_connections (environment_id, api_key_prefix, sdk_name, sdk_version, ip_address)
      VALUES ($envId, $apiKeyPrefix, $sdkName, $sdkVersion, $ipAddress)
      RETURNING id
    """.query[Int].unique
  }

  override def recordSseDisconnect(connectionId: Int): ConnectionIO[Unit] =
    // Get connection details and calculate remaining duration since last accumulation
    clock.realTimeInstant.flatMap { now =>
      for {
        connOpt <- sql"""
          SELECT environment_id, last_accumulated_at
          FROM sdk_sse_connections
          WHERE id = $connectionId AND disconnected_at IS NULL
        """.query[(Int, Instant)].option

        _ <- connOpt match {
          case Some((envId, lastAccumulated)) =>
            // Only add seconds since last heartbeat accumulation
            // Round to nearest second instead of truncating
            val durationMillis  = java.time.Duration.between(lastAccumulated, now).toMillis
            val durationSeconds = (durationMillis + 500) / 1000

            // Get project and org IDs from environment
            for {
              ids <- sql"""
                SELECT p.id, p.organization_id
                FROM environments e
                JOIN projects p ON p.id = e.project_id
                WHERE e.id = $envId
              """.query[(Int, Int)].unique

              (projectId, orgId) = ids
              bucket             = toHourBucket(now)

              // Update hourly metrics (connection count and remaining seconds since last heartbeat)
              _ <- sql"""
                INSERT INTO sdk_usage_metrics (organization_id, project_id, environment_id, bucket_start,
                                           completed_sse_sessions, sse_connection_seconds)
                VALUES ($orgId, $projectId, $envId, $bucket, 1, $durationSeconds)
                ON CONFLICT (organization_id, project_id, environment_id, bucket_start)
                DO UPDATE SET
                  completed_sse_sessions = sdk_usage_metrics.completed_sse_sessions + 1,
                  sse_connection_seconds = sdk_usage_metrics.sse_connection_seconds + $durationSeconds,
                  updated_at = now()
              """.update.run

              // Mark as disconnected instead of deleting
              _ <- sql"""
                UPDATE sdk_sse_connections
                SET disconnected_at = $now, last_accumulated_at = $now
                WHERE id = $connectionId
              """.update.run
            } yield ()

          case None =>
            // Connection not found or already disconnected, nothing to do
            org.typelevel.doobie.free.connection.pure(())
        }
      } yield ()
    }

  override def recordSseEvent(envId: Int, projectId: Int, orgId: Int): ConnectionIO[Unit] =
    recordSseEvents(envId, projectId, orgId, count = 1L)

  override def recordSseEvents(envId: Int, projectId: Int, orgId: Int, count: Long): ConnectionIO[Unit] =
    if count <= 0 then org.typelevel.doobie.free.connection.pure(())
    else
      clock.realTimeInstant.flatMap { now =>
        val bucket = toHourBucket(now)

        sql"""
          INSERT INTO sdk_usage_metrics (organization_id, project_id, environment_id, bucket_start, sse_events_sent)
          VALUES ($orgId, $projectId, $envId, $bucket, $count)
          ON CONFLICT (organization_id, project_id, environment_id, bucket_start)
          DO UPDATE SET
            sse_events_sent = sdk_usage_metrics.sse_events_sent + $count,
            updated_at = now()
        """.update.run.void
      }

  override def recordSseHeartbeat(connectionId: Int, envId: Int, projectId: Int, orgId: Int): ConnectionIO[Unit] =
    recordSseHeartbeats(connectionId, envId, projectId, orgId, count = 1L)

  override def recordSseHeartbeats(
      connectionId: Int,
      envId: Int,
      projectId: Int,
      orgId: Int,
      count: Long,
  ): ConnectionIO[Unit] =
    if count <= 0 then org.typelevel.doobie.free.connection.pure(())
    else
      clock.realTimeInstant.flatMap { now =>
        val bucket = toHourBucket(now)

        // Get last_accumulated_at, calculate seconds once, update metrics, then update last_accumulated_at
        for {
          lastAccumulatedOpt <- sql"""
            SELECT last_accumulated_at
            FROM sdk_sse_connections
            WHERE id = $connectionId AND disconnected_at IS NULL
          """.query[Instant].option

          _ <- lastAccumulatedOpt match {
            case Some(lastAccumulated) =>
              // Round to nearest second instead of truncating to avoid systematic under-counting
              val durationMillis  = java.time.Duration.between(lastAccumulated, now).toMillis
              val durationSeconds = (durationMillis + 500) / 1000

              for {
                // Record aggregated heartbeats and accumulated seconds once since the previous accumulation
                _ <- sql"""
                  INSERT INTO sdk_usage_metrics (organization_id, project_id, environment_id, bucket_start,
                                             sse_connection_seconds, sse_heartbeats_sent)
                  VALUES ($orgId, $projectId, $envId, $bucket, $durationSeconds, $count)
                  ON CONFLICT (organization_id, project_id, environment_id, bucket_start)
                  DO UPDATE SET
                    sse_connection_seconds = sdk_usage_metrics.sse_connection_seconds + $durationSeconds,
                    sse_heartbeats_sent = sdk_usage_metrics.sse_heartbeats_sent + $count,
                    updated_at = now()
                """.update.run

                // Update last_accumulated_at to now
                _ <- sql"""
                  UPDATE sdk_sse_connections
                  SET last_accumulated_at = $now
                  WHERE id = $connectionId
                """.update.run
              } yield ()

            case None =>
              // Connection not found, just record aggregated heartbeat count
              sql"""
                INSERT INTO sdk_usage_metrics (organization_id, project_id, environment_id, bucket_start, sse_heartbeats_sent)
                VALUES ($orgId, $projectId, $envId, $bucket, $count)
                ON CONFLICT (organization_id, project_id, environment_id, bucket_start)
                DO UPDATE SET
                  sse_heartbeats_sent = sdk_usage_metrics.sse_heartbeats_sent + $count,
                  updated_at = now()
              """.update.run.void
          }
        } yield ()
      }

  override def getMonthlyUsage(orgId: Int): ConnectionIO[Option[MonthlyUsage]] =
    clock.realTimeInstant.flatMap { now =>
      val yearMonth    = YearMonth.from(now.atZone(ZoneOffset.UTC))
      val startOfMonth = yearMonth.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant
      val endOfMonth   = yearMonth.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant

      sql"""
        SELECT
          $orgId,
          ${yearMonth.toString},
          COALESCE(SUM(request_count), 0),
          COALESCE(SUM(completed_sse_sessions), 0),
          COALESCE(SUM(sse_connection_seconds) / 3600.0, 0),
          COALESCE(SUM(sse_events_sent), 0)
        FROM sdk_usage_metrics
        WHERE organization_id = $orgId
          AND bucket_start >= $startOfMonth
          AND bucket_start < $endOfMonth
      """.query[MonthlyUsage].option
    }

  override def getActiveSseConnections(envId: Int): ConnectionIO[List[SseConnection]] =
    sql"""
      SELECT id, environment_id, api_key_prefix, sdk_name, sdk_version, connected_at, ip_address
      FROM sdk_sse_connections
      WHERE environment_id = $envId AND disconnected_at IS NULL
      ORDER BY connected_at DESC
    """.query[SseConnection].to[List]

  override def getActiveSseConnectionCount(orgId: Int): ConnectionIO[Int] =
    sql"""
      SELECT COUNT(*)::int
      FROM sdk_sse_connections c
      JOIN environments e ON e.id = c.environment_id
      JOIN projects p ON p.id = e.project_id
      WHERE p.organization_id = $orgId AND c.disconnected_at IS NULL
    """.query[Int].unique

  override def closeStaleConnections(staleThresholdSeconds: Int): ConnectionIO[Int] =
    clock.realTimeInstant.flatMap { now =>
      val threshold = now.minusSeconds(staleThresholdSeconds.toLong)
      val bucket    = toHourBucket(now)

      for {
        // Find stale connections (active connections with old last_accumulated_at)
        staleConns <- sql"""
          SELECT c.id, c.environment_id, c.last_accumulated_at, p.id, p.organization_id
          FROM sdk_sse_connections c
          JOIN environments e ON e.id = c.environment_id
          JOIN projects p ON p.id = e.project_id
          WHERE c.disconnected_at IS NULL AND c.last_accumulated_at < $threshold
        """.query[(Int, Int, Instant, Int, Int)].to[List]

        // Sort by (orgId, projectId, envId) to acquire row locks in deterministic order and prevent deadlocks
        _ <- staleConns.sortBy { case (_, envId, _, projectId, orgId) => (orgId, projectId, envId) }.traverse_ {
          case (connId, envId, lastAccumulated, projectId, orgId) =>
            val durationMillis  = java.time.Duration.between(lastAccumulated, now).toMillis
            val durationSeconds = (durationMillis + 500) / 1000

            sql"""
            INSERT INTO sdk_usage_metrics (organization_id, project_id, environment_id, bucket_start,
                                       completed_sse_sessions, sse_connection_seconds)
            VALUES ($orgId, $projectId, $envId, $bucket, 1, $durationSeconds)
            ON CONFLICT (organization_id, project_id, environment_id, bucket_start)
            DO UPDATE SET
              completed_sse_sessions = sdk_usage_metrics.completed_sse_sessions + 1,
              sse_connection_seconds = sdk_usage_metrics.sse_connection_seconds + $durationSeconds,
              updated_at = now()
          """.update.run >>
              sql"UPDATE sdk_sse_connections SET disconnected_at = $lastAccumulated WHERE id = $connId".update.run
        }
      } yield staleConns.size
    }
}

object UsageMetricsRepoPsql {
  def apply(clock: Clock[ConnectionIO] = Clock[ConnectionIO]): UsageMetricsRepoPsql =
    new UsageMetricsRepoPsql(clock)
}
