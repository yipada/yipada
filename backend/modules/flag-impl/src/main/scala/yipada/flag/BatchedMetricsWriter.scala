package yipada.flag

import cats.effect.syntax.spawn.*
import cats.effect.{Ref, Resource, Temporal}
import cats.syntax.all.*
import cats.{~>, Applicative}
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import yipada.flag.db.{FlagRepo, TelemetryRepo, UsageMetricsRepo}
import yipada.flag.http.endpoints.SseMetricsCallbacks
import yipada.flag.model.{Environment, SdkTelemetry}
import yipada.metrics.{BatchedFlushMetrics, Metrics}

import scala.concurrent.duration.*

/**
 * Batched metrics writer that buffers telemetry in Ref-based accumulators and flushes to the DB periodically via a
 * background fiber. This replaces direct per-request DB writes to reduce connection pool pressure.
 *
 * @tparam F
 *   The effect type (e.g. IO)
 * @tparam G
 *   The database effect type (e.g. ConnectionIO)
 */
class BatchedMetricsWriter[F[_]: Temporal: Logger, G[_]: Applicative] private[flag] (
    readModelRepo: FlagRepo[G],
    telemetryRepo: TelemetryRepo[G],
    usageMetricsRepo: UsageMetricsRepo[G],
    transact: G ~> F,
    flushMetrics: BatchedFlushMetrics[F],
    // Accumulators
    requestCounts: Ref[F, Map[BatchedMetricsWriter.RequestKey, BatchedMetricsWriter.RequestCounts]],
    telemetryCounts: Ref[F, Map[BatchedMetricsWriter.TelemetryKey, BatchedMetricsWriter.TelemetryEntry]],
    observedKeys: Ref[F, Map[Int, Set[String]]],
    sseEventCounts: Ref[F, Map[BatchedMetricsWriter.SseEventKey, Long]],
    sseHeartbeatCounts: Ref[F, Map[BatchedMetricsWriter.SseHeartbeatKey, Long]],
    sseConnections: Ref[F, Map[Int, BatchedMetricsWriter.SseConnectionState]],
) {
  import BatchedMetricsWriter.*

  private val slowSectionFlushWarnThreshold = 1.second
  private val slowCycleFlushWarnThreshold   = 2.seconds
  private val largeBatchInfoThreshold       = 1000

  val onEvaluation: (Int, Set[String]) => F[Unit] = { (projectId, keys) =>
    observedKeys.update { m =>
      m.updatedWith(projectId) {
        case Some(existing) => Some(existing ++ keys)
        case None           => Some(keys)
      }
    }
  }

  val onTelemetry: (Int, SdkTelemetry) => F[Unit] = { (projectId, telemetry) =>
    val key = TelemetryKey(projectId, telemetry.sdkName, telemetry.sdkVersion)
    telemetryCounts.update { m =>
      m.updatedWith(key) {
        case Some(entry) => Some(entry.copy(count = entry.count + 1, latest = telemetry))
        case None        => Some(TelemetryEntry(1, telemetry))
      }
    }
  }

  val onRequest: (Environment, Boolean) => F[Unit] = { (env, isBulk) =>
    val key = RequestKey(env.id, env.projectId, env.organizationId)
    requestCounts.update { m =>
      m.updatedWith(key) {
        case Some(counts) =>
          if isBulk then Some(counts.copy(bulk = counts.bulk + 1))
          else Some(counts.copy(single = counts.single + 1))
        case None =>
          if isBulk then Some(RequestCounts(0, 1))
          else Some(RequestCounts(1, 0))
      }
    }
  }

  def sseCallbacks(metrics: Metrics[F]): F[SseMetricsCallbacks[F]] =
    Ref.of[F, Map[Int, SseConnectionInfo]](Map.empty).map { connectionInfoRef =>
      SseMetricsCallbacks[F](
        onConnect = (env, apiKeyPrefix, sdkInfo, ipAddress) =>
          for {
            // Connect must be synchronous - returns DB-generated connection ID
            connId <- transact(usageMetricsRepo.recordSseConnect(env.id, apiKeyPrefix, sdkInfo, ipAddress))
            now    <- Temporal[F].realTimeInstant
            info = SseConnectionInfo(env.organizationId.toString, env.projectName, env.name)
            _ <- connectionInfoRef.update(_ + (connId -> info))
            _ <- sseConnections
              .update(_ + (connId -> SseConnectionState(env.id, env.projectId, env.organizationId, now)))
            _ <- metrics.sseConnectionActive(info.org, info.project, info.env)
          } yield connId,
        onDisconnect = connectionId =>
          for {
            infoOpt <- connectionInfoRef.modify(m => (m - connectionId, m.get(connectionId)))
            _       <- infoOpt.traverse_(i => metrics.sseConnectionClosed(i.org, i.project, i.env))
            // Disconnect must be synchronous - updates DB with final duration
            _ <- transact(usageMetricsRepo.recordSseDisconnect(connectionId))
            _ <- sseConnections.update(_ - connectionId)
          } yield (),
        onEvent = env => {
          val key = SseEventKey(env.id, env.projectId, env.organizationId)
          sseEventCounts.update(m => m.updatedWith(key)(n => Some(n.getOrElse(0L) + 1)))
        },
        onHeartbeat = (env, connectionId) => {
          val key = SseHeartbeatKey(connectionId, env.id, env.projectId, env.organizationId)
          sseHeartbeatCounts.update(m => m.updatedWith(key)(n => Some(n.getOrElse(0L) + 1)))
        },
      )
    }

  /**
   * Writes a snapshot in one transaction. If that fails, each entry is retried in its own transaction: when some succeed,
   * the failures are entry specific (for example a foreign key violation for a deleted environment) and are dropped so
   * they cannot block every later flush. When nothing succeeds the cause is probably transient (database down), so the
   * whole snapshot is restored for the next cycle.
   */
  private def flushSection[K, V](
      name: String,
      snapshot: Map[K, V],
      restore: Map[K, V] => F[Unit],
      entries: List[(K, V)],
  )(write: ((K, V)) => G[Unit]): F[Unit] =
    transact(entries.traverse_(write)).handleErrorWith { err =>
      swallowInstrumentationError(flushMetrics.incrementSectionFailure(name)) >>
        Logger[F].warn(err)(s"Failed to flush $name in one transaction, retrying per entry") >>
        entries.traverse(e => transact(write(e)).attempt.map(r => (e, r))).flatMap { results =>
          val failures = results.collect { case (e, Left(t)) => (e, t) }
          if failures.nonEmpty && failures.size == results.size then
            Logger[F].warn(s"Flush of $name failed for all ${results.size} entries, restoring for retry") >>
              restore(snapshot)
          else
            failures.headOption.traverse_ { case (_, t) =>
              Logger[F].error(t)(s"Dropping ${failures.size} $name entries that fail permanently")
            }
        }
    }

  private[flag] def flush: F[Unit] = {
    val flushRequests = for {
      snapshot <- requestCounts.getAndSet(Map.empty)
      size = snapshot.size
      start <- Temporal[F].monotonic
      _     <- flushSection(
        "requests",
        snapshot,
        s => requestCounts.update(mergeRequests(s, _)),
        snapshot.toList.sortBy(_._1),
      ) { case (key, counts) =>
        usageMetricsRepo.recordRequests(key.envId, key.projectId, key.orgId, counts.single, counts.bulk)
      }
      end <- Temporal[F].monotonic
      _   <- logSectionFlush("requests", size, end - start)
    } yield size

    val flushTelemetry = for {
      snapshot <- telemetryCounts.getAndSet(Map.empty)
      size = snapshot.size
      start <- Temporal[F].monotonic
      _     <- flushSection("telemetry", snapshot, s => telemetryCounts.update(mergeTelemetry(s, _)), snapshot.toList) {
        case (key, entry) =>
          telemetryRepo.recordTelemetryCount(key.projectId, entry.latest, entry.count)
      }
      end <- Temporal[F].monotonic
      _   <- logSectionFlush("telemetry", size, end - start)
    } yield size

    val flushObservedKeys = for {
      snapshot <- observedKeys.getAndSet(Map.empty)
      size = snapshot.size
      start <- Temporal[F].monotonic
      _ <- flushSection("observed-keys", snapshot, s => observedKeys.update(mergeObservedKeys(s, _)), snapshot.toList) {
        case (projectId, keys) =>
          readModelRepo.recordObservedKeys(projectId, keys)
      }
      end <- Temporal[F].monotonic
      _   <- logSectionFlush("observed-keys", size, end - start)
    } yield size

    val flushSseEvents = for {
      snapshot <- sseEventCounts.getAndSet(Map.empty)
      size = snapshot.size
      start <- Temporal[F].monotonic
      _     <- flushSection(
        "sse-events",
        snapshot,
        s => sseEventCounts.update(mergeSseEvents(s, _)),
        snapshot.toList.sortBy(_._1),
      ) { case (key, count) =>
        usageMetricsRepo.recordSseEvents(key.envId, key.projectId, key.orgId, count)
      }
      end <- Temporal[F].monotonic
      _   <- logSectionFlush("sse-events", size, end - start)
    } yield size

    val flushSseHeartbeats = for {
      snapshot <- sseHeartbeatCounts.getAndSet(Map.empty)
      size = snapshot.size
      start <- Temporal[F].monotonic
      _     <- flushSection(
        "sse-heartbeats",
        snapshot,
        s => sseHeartbeatCounts.update(mergeSseHeartbeats(s, _)),
        snapshot.toList.sortBy(_._1),
      ) { case (key, count) =>
        usageMetricsRepo.recordSseHeartbeats(key.connectionId, key.envId, key.projectId, key.orgId, count)
      }
      end <- Temporal[F].monotonic
      _   <- logSectionFlush("sse-heartbeats", size, end - start)
    } yield size

    for {
      cycleStart <- Temporal[F].monotonic
      requests   <- flushRequests
      telemetry  <- flushTelemetry
      keys       <- flushObservedKeys
      events     <- flushSseEvents
      heartbeats <- flushSseHeartbeats
      cycleEnd   <- Temporal[F].monotonic
      _          <- logCycleFlushSummary(
        requests = requests,
        telemetry = telemetry,
        observedKeys = keys,
        sseEvents = events,
        sseHeartbeats = heartbeats,
        duration = cycleEnd - cycleStart,
      )
    } yield ()
  }

  private def logSectionFlush(section: String, snapshotSize: Int, duration: FiniteDuration): F[Unit] =
    if snapshotSize <= 0 then Applicative[F].unit
    else {
      val observe = swallowInstrumentationError(
        flushMetrics.observeSectionFlush(section, snapshotSize, duration.toNanos / 1e9)
      )
      val msg = s"Flushed $section metrics batch entries=$snapshotSize durationMs=${duration.toMillis}"
      val log =
        if duration >= slowSectionFlushWarnThreshold then Logger[F].warn(msg)
        else if snapshotSize >= largeBatchInfoThreshold then Logger[F].info(msg)
        else Logger[F].debug(msg)
      observe >> log
    }

  private def logCycleFlushSummary(
      requests: Int,
      telemetry: Int,
      observedKeys: Int,
      sseEvents: Int,
      sseHeartbeats: Int,
      duration: FiniteDuration,
  ): F[Unit] = {
    val totalEntries = requests + telemetry + observedKeys + sseEvents + sseHeartbeats
    if totalEntries <= 0 then Applicative[F].unit
    else {
      val observe = swallowInstrumentationError(
        flushMetrics.observeCycleFlush(totalEntries, duration.toNanos / 1e9)
      )
      val msg =
        s"Flush cycle totalEntries=$totalEntries durationMs=${duration.toMillis} requests=$requests telemetry=$telemetry observedKeys=$observedKeys sseEvents=$sseEvents sseHeartbeats=$sseHeartbeats"
      val log =
        if duration >= slowCycleFlushWarnThreshold then Logger[F].warn(msg)
        else Logger[F].debug(msg)
      observe >> log
    }
  }

  private def swallowInstrumentationError(fa: F[Unit]): F[Unit] =
    fa.handleErrorWith(err => Logger[F].warn(err)("Failed to record batched flush instrumentation"))

  private def mergeRequests(
      a: Map[RequestKey, RequestCounts],
      b: Map[RequestKey, RequestCounts],
  ): Map[RequestKey, RequestCounts] =
    a.foldLeft(b) { case (acc, (key, counts)) =>
      acc.updatedWith(key) {
        case Some(existing) => Some(RequestCounts(existing.single + counts.single, existing.bulk + counts.bulk))
        case None           => Some(counts)
      }
    }

  private def mergeTelemetry(
      a: Map[TelemetryKey, TelemetryEntry],
      b: Map[TelemetryKey, TelemetryEntry],
  ): Map[TelemetryKey, TelemetryEntry] =
    a.foldLeft(b) { case (acc, (key, entry)) =>
      acc.updatedWith(key) {
        case Some(existing) => Some(TelemetryEntry(existing.count + entry.count, entry.latest))
        case None           => Some(entry)
      }
    }

  private def mergeObservedKeys(
      a: Map[Int, Set[String]],
      b: Map[Int, Set[String]],
  ): Map[Int, Set[String]] =
    a.foldLeft(b) { case (acc, (projectId, keys)) =>
      acc.updatedWith(projectId) {
        case Some(existing) => Some(existing ++ keys)
        case None           => Some(keys)
      }
    }

  private def mergeSseEvents(
      a: Map[SseEventKey, Long],
      b: Map[SseEventKey, Long],
  ): Map[SseEventKey, Long] =
    a.foldLeft(b) { case (acc, (key, count)) =>
      acc.updatedWith(key)(n => Some(n.getOrElse(0L) + count))
    }

  private def mergeSseHeartbeats(
      a: Map[SseHeartbeatKey, Long],
      b: Map[SseHeartbeatKey, Long],
  ): Map[SseHeartbeatKey, Long] =
    a.foldLeft(b) { case (acc, (key, count)) =>
      acc.updatedWith(key)(n => Some(n.getOrElse(0L) + count))
    }
}

object BatchedMetricsWriter {

  case class RequestKey(envId: Int, projectId: Int, orgId: Int)
  case class RequestCounts(single: Long, bulk: Long)

  case class TelemetryKey(projectId: Int, sdkName: String, sdkVersion: String)
  case class TelemetryEntry(count: Long, latest: SdkTelemetry)

  case class SseEventKey(envId: Int, projectId: Int, orgId: Int)
  case class SseHeartbeatKey(connectionId: Int, envId: Int, projectId: Int, orgId: Int)
  case class SseConnectionState(envId: Int, projectId: Int, orgId: Int, lastAccumulatedAt: java.time.Instant)
  case class SseConnectionInfo(org: String, project: String, env: String)

  // Deterministic ordering by primary key fields ensures all api-server instances
  // acquire row locks in the same order, preventing deadlocks on concurrent upserts.
  given Ordering[RequestKey]      = Ordering.by(k => (k.orgId, k.projectId, k.envId))
  given Ordering[SseEventKey]     = Ordering.by(k => (k.orgId, k.projectId, k.envId))
  given Ordering[SseHeartbeatKey] = Ordering.by(k => (k.orgId, k.projectId, k.envId, k.connectionId))

  private val flushInterval = 5.seconds

  def create[F[_]: Temporal: Logger](
      readModelRepo: FlagRepo[ConnectionIO],
      telemetryRepo: TelemetryRepo[ConnectionIO],
      usageMetricsRepo: UsageMetricsRepo[ConnectionIO],
      xa: ConnectionIO ~> F,
  ): Resource[F, BatchedMetricsWriter[F, ConnectionIO]] =
    create(readModelRepo, telemetryRepo, usageMetricsRepo, xa, BatchedFlushMetrics.noop[F])

  def create[F[_]: Temporal: Logger](
      readModelRepo: FlagRepo[ConnectionIO],
      telemetryRepo: TelemetryRepo[ConnectionIO],
      usageMetricsRepo: UsageMetricsRepo[ConnectionIO],
      xa: ConnectionIO ~> F,
      flushMetrics: BatchedFlushMetrics[F],
  ): Resource[F, BatchedMetricsWriter[F, ConnectionIO]] =
    createGeneric(readModelRepo, telemetryRepo, usageMetricsRepo, xa, flushMetrics)

  private[flag] def createGeneric[F[_]: Temporal: Logger, G[_]: Applicative](
      readModelRepo: FlagRepo[G],
      telemetryRepo: TelemetryRepo[G],
      usageMetricsRepo: UsageMetricsRepo[G],
      xa: G ~> F,
  ): Resource[F, BatchedMetricsWriter[F, G]] =
    createGeneric(readModelRepo, telemetryRepo, usageMetricsRepo, xa, BatchedFlushMetrics.noop[F])

  private[flag] def createGeneric[F[_]: Temporal: Logger, G[_]: Applicative](
      readModelRepo: FlagRepo[G],
      telemetryRepo: TelemetryRepo[G],
      usageMetricsRepo: UsageMetricsRepo[G],
      xa: G ~> F,
      flushMetrics: BatchedFlushMetrics[F],
  ): Resource[F, BatchedMetricsWriter[F, G]] =
    for {
      requestCounts      <- Resource.eval(Ref.of[F, Map[RequestKey, RequestCounts]](Map.empty))
      telemetryCounts    <- Resource.eval(Ref.of[F, Map[TelemetryKey, TelemetryEntry]](Map.empty))
      observedKeys       <- Resource.eval(Ref.of[F, Map[Int, Set[String]]](Map.empty))
      sseEventCounts     <- Resource.eval(Ref.of[F, Map[SseEventKey, Long]](Map.empty))
      sseHeartbeatCounts <- Resource.eval(Ref.of[F, Map[SseHeartbeatKey, Long]](Map.empty))
      sseConnections     <- Resource.eval(Ref.of[F, Map[Int, SseConnectionState]](Map.empty))

      writer = new BatchedMetricsWriter[F, G](
        readModelRepo,
        telemetryRepo,
        usageMetricsRepo,
        xa,
        flushMetrics,
        requestCounts,
        telemetryCounts,
        observedKeys,
        sseEventCounts,
        sseHeartbeatCounts,
        sseConnections,
      )

      // Background fiber that flushes every 5 seconds
      _ <- Resource.make(
        (Temporal[F].sleep(flushInterval) >> writer.flush).foreverM.start
      )(fiber =>
        // On shutdown: cancel the fiber, then do a final flush
        fiber.cancel >> writer.flush.handleErrorWith(err => Logger[F].warn(err)("Final flush on shutdown failed"))
      )
    } yield writer
}
