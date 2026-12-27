package yipada.flag

import cats.effect.testing.scalatest.AsyncIOSpec
import cats.effect.{IO, Ref}
import cats.syntax.all.*
import cats.~>
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import yipada.flag.db.{FlagRepo, TelemetryRepo, UsageMetricsRepo}
import yipada.flag.model.*
import yipada.metrics.{BatchedFlushMetrics, Metrics}

class BatchedMetricsWriterTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  given Logger[IO] = NoOpLogger[IO]

  // ==================== Test Fixtures ====================

  private val testEnv = Environment(
    id = 42,
    projectId = 1,
    organizationId = 10,
    projectName = "test-project",
    name = "Development",
    apiKeys = Seq("test-key"),
    flags = Seq.empty,
  )

  private val testEnv2 = testEnv.copy(id = 43, projectId = 2, name = "Staging")

  private val testTelemetry = SdkTelemetry("yipada-js", "1.0.0", ClientType.Native)

  private def noopMetrics: Metrics[IO] = new Metrics[IO] {
    def flagEvaluationTotal(org: String, project: String, env: String, flagKey: String, result: String): IO[Unit] =
      IO.unit
    def flagEvaluationDuration(
        org: String,
        project: String,
        env: String,
        flagKey: String,
        durationSeconds: Double,
    ): IO[Unit]                                                                  = IO.unit
    def flagCacheHit: IO[Unit]                                                   = IO.unit
    def flagCacheMiss: IO[Unit]                                                  = IO.unit
    def sseConnectionActive(org: String, project: String, env: String): IO[Unit] = IO.unit
    def sseConnectionClosed(org: String, project: String, env: String): IO[Unit] = IO.unit
  }

  // ==================== Recording Repos (IO-based for testing) ====================

  case class RequestBatchRecord(envId: Int, projectId: Int, orgId: Int, singleCount: Long, bulkCount: Long)
  case class TelemetryRecord(projectId: Int, telemetry: SdkTelemetry, count: Long)
  case class ObservedKeysRecord(projectId: Int, keys: Set[String])
  case class SseEventBatchRecord(envId: Int, projectId: Int, orgId: Int, count: Long)
  case class SseHeartbeatBatchRecord(connectionId: Int, envId: Int, projectId: Int, orgId: Int, count: Long)

  class RecordingRepos(
      val requestLog: Ref[IO, List[RequestBatchRecord]],
      val telemetryLog: Ref[IO, List[TelemetryRecord]],
      val observedKeysLog: Ref[IO, List[ObservedKeysRecord]],
      val sseEventLog: Ref[IO, List[SseEventBatchRecord]],
      val sseHeartbeatLog: Ref[IO, List[SseHeartbeatBatchRecord]],
  ) {
    val usageMetricsRepo: UsageMetricsRepo[IO] = new UsageMetricsRepo[IO] {
      def recordRequest(envId: Int, projectId: Int, orgId: Int, isBulk: Boolean): IO[Unit] =
        if isBulk then recordRequests(envId, projectId, orgId, singleCount = 0L, bulkCount = 1L)
        else recordRequests(envId, projectId, orgId, singleCount = 1L, bulkCount = 0L)

      def recordRequests(envId: Int, projectId: Int, orgId: Int, singleCount: Long, bulkCount: Long): IO[Unit] =
        requestLog.update(_ :+ RequestBatchRecord(envId, projectId, orgId, singleCount, bulkCount))

      def recordSseConnect(
          envId: Int,
          apiKeyPrefix: String,
          sdkInfo: SdkTelemetry,
          ipAddress: Option[String],
      ): IO[Int] =
        IO.pure(1)

      def recordSseDisconnect(connectionId: Int): IO[Unit] = IO.unit

      def recordSseEvent(envId: Int, projectId: Int, orgId: Int): IO[Unit] =
        recordSseEvents(envId, projectId, orgId, count = 1L)

      def recordSseEvents(envId: Int, projectId: Int, orgId: Int, count: Long): IO[Unit] =
        sseEventLog.update(_ :+ SseEventBatchRecord(envId, projectId, orgId, count))

      def recordSseHeartbeat(connectionId: Int, envId: Int, projectId: Int, orgId: Int): IO[Unit] =
        recordSseHeartbeats(connectionId, envId, projectId, orgId, count = 1L)

      def recordSseHeartbeats(connectionId: Int, envId: Int, projectId: Int, orgId: Int, count: Long): IO[Unit] =
        sseHeartbeatLog.update(_ :+ SseHeartbeatBatchRecord(connectionId, envId, projectId, orgId, count))

      def getMonthlyUsage(orgId: Int): IO[Option[MonthlyUsage]]        = IO.pure(None)
      def getActiveSseConnections(envId: Int): IO[List[SseConnection]] = IO.pure(Nil)
      def getActiveSseConnectionCount(orgId: Int): IO[Int]             = IO.pure(0)
      def closeStaleConnections(staleThresholdSeconds: Int): IO[Int]   = IO.pure(0)
    }

    val telemetryRepo: TelemetryRepo[IO] = new TelemetryRepo[IO] {
      def recordTelemetryCount(projectId: Int, telemetry: SdkTelemetry, count: Long): IO[Unit] =
        telemetryLog.update(_ :+ TelemetryRecord(projectId, telemetry, count))
      def getByProject(projectId: Int): IO[List[SdkTelemetryRecord]] = IO.pure(Nil)
      def getSummaryByProject(projectId: Int): IO[Map[String, Long]] = IO.pure(Map.empty)
    }

    val flagRepo: FlagRepo[IO] = new FlagRepo[IO] {
      def listAll: IO[List[Environment]]                                  = IO.pure(Nil)
      def getByApiKey(apiKey: String): IO[Option[Environment]]            = IO.pure(None)
      def updateApiKeyLastUsed(apiKey: String): IO[Unit]                  = IO.unit
      def recordObservedKeys(projectId: Int, keys: Set[String]): IO[Unit] =
        observedKeysLog.update(_ :+ ObservedKeysRecord(projectId, keys))
    }
  }

  private def createRecordingRepos: IO[RecordingRepos] =
    for {
      requests      <- Ref.of[IO, List[RequestBatchRecord]](Nil)
      telemetry     <- Ref.of[IO, List[TelemetryRecord]](Nil)
      observedKeys  <- Ref.of[IO, List[ObservedKeysRecord]](Nil)
      sseEvents     <- Ref.of[IO, List[SseEventBatchRecord]](Nil)
      sseHeartbeats <- Ref.of[IO, List[SseHeartbeatBatchRecord]](Nil)
    } yield RecordingRepos(requests, telemetry, observedKeys, sseEvents, sseHeartbeats)

  /** Identity natural transformation (IO ~> IO) for testing */
  private val identityXa: IO ~> IO = new (IO ~> IO) {
    def apply[A](fa: IO[A]): IO[A] = fa
  }

  /** Create a BatchedMetricsWriter without the background fiber, for manual flush testing */
  private def createWriter(repos: RecordingRepos): IO[BatchedMetricsWriter[IO, IO]] =
    for {
      requestCounts   <- Ref.of[IO, Map[BatchedMetricsWriter.RequestKey, BatchedMetricsWriter.RequestCounts]](Map.empty)
      telemetryCounts <- Ref.of[IO, Map[BatchedMetricsWriter.TelemetryKey, BatchedMetricsWriter.TelemetryEntry]](
        Map.empty
      )
      observedKeys       <- Ref.of[IO, Map[Int, Set[String]]](Map.empty)
      sseEventCounts     <- Ref.of[IO, Map[BatchedMetricsWriter.SseEventKey, Long]](Map.empty)
      sseHeartbeatCounts <- Ref.of[IO, Map[BatchedMetricsWriter.SseHeartbeatKey, Long]](Map.empty)
      sseConnections     <- Ref.of[IO, Map[Int, BatchedMetricsWriter.SseConnectionState]](Map.empty)
    } yield new BatchedMetricsWriter[IO, IO](
      repos.flagRepo,
      repos.telemetryRepo,
      repos.usageMetricsRepo,
      identityXa,
      BatchedFlushMetrics.noop[IO],
      requestCounts,
      telemetryCounts,
      observedKeys,
      sseEventCounts,
      sseHeartbeatCounts,
      sseConnections,
    )

  // ==================== Tests ====================

  "BatchedMetricsWriter" should "coalesce multiple requests for the same env into batched flush" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- (1 to 100).toList.traverse_(_ => writer.onRequest(testEnv, false))
      _      <- writer.flush
      log    <- repos.requestLog.get
    } yield {
      log.length shouldBe 1
      log.head shouldBe RequestBatchRecord(envId = 42, projectId = 1, orgId = 10, singleCount = 100, bulkCount = 0)
    }
  }

  it should "coalesce requests across multiple environments" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- (1 to 5).toList.traverse_(_ => writer.onRequest(testEnv, false))
      _      <- (1 to 3).toList.traverse_(_ => writer.onRequest(testEnv2, true))
      _      <- writer.flush
      log    <- repos.requestLog.get
    } yield {
      val env1Records = log.filter(_.envId == 42)
      val env2Records = log.filter(_.envId == 43)
      env1Records.length shouldBe 1
      env2Records.length shouldBe 1
      env1Records.head.singleCount shouldBe 5
      env1Records.head.bulkCount shouldBe 0
      env2Records.head.singleCount shouldBe 0
      env2Records.head.bulkCount shouldBe 3
    }
  }

  it should "reset accumulators after flush" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- (1 to 10).toList.traverse_(_ => writer.onRequest(testEnv, false))
      _      <- writer.flush
      log1   <- repos.requestLog.get
      _      <- (1 to 5).toList.traverse_(_ => writer.onRequest(testEnv, false))
      _      <- writer.flush
      log2   <- repos.requestLog.get
    } yield {
      log1 shouldBe List(RequestBatchRecord(envId = 42, projectId = 1, orgId = 10, singleCount = 10, bulkCount = 0))
      log2 shouldBe List(
        RequestBatchRecord(envId = 42, projectId = 1, orgId = 10, singleCount = 10, bulkCount = 0),
        RequestBatchRecord(envId = 42, projectId = 1, orgId = 10, singleCount = 5, bulkCount = 0),
      )
    }
  }

  it should "deduplicate observed keys across multiple calls" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- writer.onEvaluation(1, Set("key-a", "key-b"))
      _      <- writer.onEvaluation(1, Set("key-b", "key-c"))
      _      <- writer.onEvaluation(1, Set("key-a", "key-d"))
      _      <- writer.flush
      log    <- repos.observedKeysLog.get
    } yield {
      log.length shouldBe 1
      log.head.projectId shouldBe 1
      log.head.keys shouldBe Set("key-a", "key-b", "key-c", "key-d")
    }
  }

  it should "separate observed keys by project" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- writer.onEvaluation(1, Set("key-a"))
      _      <- writer.onEvaluation(2, Set("key-b"))
      _      <- writer.flush
      log    <- repos.observedKeysLog.get
    } yield {
      log.length shouldBe 2
      log.find(_.projectId == 1).get.keys shouldBe Set("key-a")
      log.find(_.projectId == 2).get.keys shouldBe Set("key-b")
    }
  }

  it should "deduplicate telemetry by project/sdk/version" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- writer.onTelemetry(1, testTelemetry)
      _      <- writer.onTelemetry(1, testTelemetry)
      _      <- writer.onTelemetry(1, testTelemetry)
      _      <- writer.flush
      log    <- repos.telemetryLog.get
    } yield {
      log.length shouldBe 1
      log.head.projectId shouldBe 1
      log.head.telemetry shouldBe testTelemetry
      log.head.count shouldBe 3
    }
  }

  it should "keep different telemetry versions separate" in {
    val v2 = testTelemetry.copy(sdkVersion = "2.0.0")
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- writer.onTelemetry(1, testTelemetry)
      _      <- writer.onTelemetry(1, v2)
      _      <- writer.flush
      log    <- repos.telemetryLog.get
    } yield {
      log.length shouldBe 2
      log.map(_.count).toSet shouldBe Set(1L)
    }
  }

  it should "batch SSE events" in {
    for {
      repos     <- createRecordingRepos
      writer    <- createWriter(repos)
      callbacks <- writer.sseCallbacks(noopMetrics)
      _         <- (1 to 10).toList.traverse_(_ => callbacks.onEvent(testEnv))
      _         <- writer.flush
      log       <- repos.sseEventLog.get
    } yield log shouldBe List(SseEventBatchRecord(envId = 42, projectId = 1, orgId = 10, count = 10))
  }

  it should "batch SSE heartbeats" in {
    for {
      repos     <- createRecordingRepos
      writer    <- createWriter(repos)
      callbacks <- writer.sseCallbacks(noopMetrics)
      _         <- (1 to 7).toList.traverse_(_ => callbacks.onHeartbeat(testEnv, 123))
      _         <- writer.flush
      log       <- repos.sseHeartbeatLog.get
    } yield log shouldBe List(
      SseHeartbeatBatchRecord(connectionId = 123, envId = 42, projectId = 1, orgId = 10, count = 7)
    )
  }

  it should "flush nothing when accumulators are empty" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- writer.flush
      reqLog <- repos.requestLog.get
      telLog <- repos.telemetryLog.get
      keyLog <- repos.observedKeysLog.get
      eveLog <- repos.sseEventLog.get
    } yield {
      reqLog shouldBe empty
      telLog shouldBe empty
      keyLog shouldBe empty
      eveLog shouldBe empty
    }
  }

  it should "handle mixed bulk and single requests" in {
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- writer.onRequest(testEnv, false)
      _      <- writer.onRequest(testEnv, true)
      _      <- writer.onRequest(testEnv, false)
      _      <- writer.flush
      log    <- repos.requestLog.get
    } yield log shouldBe List(RequestBatchRecord(envId = 42, projectId = 1, orgId = 10, singleCount = 2, bulkCount = 1))
  }

  it should "restore data on flush failure for retry" in {
    // Create a repo that fails on recordRequest
    for {
      repos     <- createRecordingRepos
      failCount <- Ref.of[IO, Int](0)
      failingRepo = new UsageMetricsRepo[IO] {
        def recordRequest(envId: Int, projectId: Int, orgId: Int, isBulk: Boolean): IO[Unit] =
          if isBulk then recordRequests(envId, projectId, orgId, singleCount = 0L, bulkCount = 1L)
          else recordRequests(envId, projectId, orgId, singleCount = 1L, bulkCount = 0L)

        def recordRequests(envId: Int, projectId: Int, orgId: Int, singleCount: Long, bulkCount: Long): IO[Unit] =
          failCount.get.flatMap { count =>
            if count < 2 then failCount.update(_ + 1) >> IO.raiseError(new RuntimeException("DB down"))
            else repos.usageMetricsRepo.recordRequests(envId, projectId, orgId, singleCount, bulkCount)
          }
        def recordSseConnect(
            envId: Int,
            apiKeyPrefix: String,
            sdkInfo: SdkTelemetry,
            ipAddress: Option[String],
        ): IO[Int] =
          IO.pure(1)
        def recordSseDisconnect(connectionId: Int): IO[Unit]                                        = IO.unit
        def recordSseEvent(envId: Int, projectId: Int, orgId: Int): IO[Unit]                        = IO.unit
        def recordSseEvents(envId: Int, projectId: Int, orgId: Int, count: Long): IO[Unit]          = IO.unit
        def recordSseHeartbeat(connectionId: Int, envId: Int, projectId: Int, orgId: Int): IO[Unit] = IO.unit
        def recordSseHeartbeats(connectionId: Int, envId: Int, projectId: Int, orgId: Int, count: Long): IO[Unit] =
          IO.unit
        def getMonthlyUsage(orgId: Int): IO[Option[MonthlyUsage]]        = IO.pure(None)
        def getActiveSseConnections(envId: Int): IO[List[SseConnection]] = IO.pure(Nil)
        def getActiveSseConnectionCount(orgId: Int): IO[Int]             = IO.pure(0)
        def closeStaleConnections(staleThresholdSeconds: Int): IO[Int]   = IO.pure(0)
      }

      requestCounts   <- Ref.of[IO, Map[BatchedMetricsWriter.RequestKey, BatchedMetricsWriter.RequestCounts]](Map.empty)
      telemetryCounts <- Ref.of[IO, Map[BatchedMetricsWriter.TelemetryKey, BatchedMetricsWriter.TelemetryEntry]](
        Map.empty
      )
      observedKeys       <- Ref.of[IO, Map[Int, Set[String]]](Map.empty)
      sseEventCounts     <- Ref.of[IO, Map[BatchedMetricsWriter.SseEventKey, Long]](Map.empty)
      sseHeartbeatCounts <- Ref.of[IO, Map[BatchedMetricsWriter.SseHeartbeatKey, Long]](Map.empty)
      sseConnections     <- Ref.of[IO, Map[Int, BatchedMetricsWriter.SseConnectionState]](Map.empty)

      writer = new BatchedMetricsWriter[IO, IO](
        repos.flagRepo,
        repos.telemetryRepo,
        failingRepo,
        identityXa,
        BatchedFlushMetrics.noop[IO],
        requestCounts,
        telemetryCounts,
        observedKeys,
        sseEventCounts,
        sseHeartbeatCounts,
        sseConnections,
      )

      // Add data and flush (should fail and restore)
      _    <- writer.onRequest(testEnv, false)
      _    <- writer.flush
      log1 <- repos.requestLog.get

      // Second flush should succeed (the batch and the per-entry retry both failed, so failCount is now 2)
      _    <- writer.flush
      log2 <- repos.requestLog.get
    } yield {
      // First flush failed, so no records written
      log1 shouldBe empty
      // Second flush succeeds with the restored data
      log2 shouldBe List(RequestBatchRecord(envId = 42, projectId = 1, orgId = 10, singleCount = 1, bulkCount = 0))
    }
  }

  it should "drop permanently failing entries without blocking the others" in {
    // Create a repo that fails on recordRequest
    for {
      repos <- createRecordingRepos
      failingRepo = new UsageMetricsRepo[IO] {
        def recordRequest(envId: Int, projectId: Int, orgId: Int, isBulk: Boolean): IO[Unit] =
          if isBulk then recordRequests(envId, projectId, orgId, singleCount = 0L, bulkCount = 1L)
          else recordRequests(envId, projectId, orgId, singleCount = 1L, bulkCount = 0L)

        def recordRequests(envId: Int, projectId: Int, orgId: Int, singleCount: Long, bulkCount: Long): IO[Unit] =
          if envId == 42 then IO.raiseError(new RuntimeException("FK violation"))
          else repos.usageMetricsRepo.recordRequests(envId, projectId, orgId, singleCount, bulkCount)
        def recordSseConnect(
            envId: Int,
            apiKeyPrefix: String,
            sdkInfo: SdkTelemetry,
            ipAddress: Option[String],
        ): IO[Int] =
          IO.pure(1)
        def recordSseDisconnect(connectionId: Int): IO[Unit]                                        = IO.unit
        def recordSseEvent(envId: Int, projectId: Int, orgId: Int): IO[Unit]                        = IO.unit
        def recordSseEvents(envId: Int, projectId: Int, orgId: Int, count: Long): IO[Unit]          = IO.unit
        def recordSseHeartbeat(connectionId: Int, envId: Int, projectId: Int, orgId: Int): IO[Unit] = IO.unit
        def recordSseHeartbeats(connectionId: Int, envId: Int, projectId: Int, orgId: Int, count: Long): IO[Unit] =
          IO.unit
        def getMonthlyUsage(orgId: Int): IO[Option[MonthlyUsage]]        = IO.pure(None)
        def getActiveSseConnections(envId: Int): IO[List[SseConnection]] = IO.pure(Nil)
        def getActiveSseConnectionCount(orgId: Int): IO[Int]             = IO.pure(0)
        def closeStaleConnections(staleThresholdSeconds: Int): IO[Int]   = IO.pure(0)
      }

      requestCounts   <- Ref.of[IO, Map[BatchedMetricsWriter.RequestKey, BatchedMetricsWriter.RequestCounts]](Map.empty)
      telemetryCounts <- Ref.of[IO, Map[BatchedMetricsWriter.TelemetryKey, BatchedMetricsWriter.TelemetryEntry]](
        Map.empty
      )
      observedKeys       <- Ref.of[IO, Map[Int, Set[String]]](Map.empty)
      sseEventCounts     <- Ref.of[IO, Map[BatchedMetricsWriter.SseEventKey, Long]](Map.empty)
      sseHeartbeatCounts <- Ref.of[IO, Map[BatchedMetricsWriter.SseHeartbeatKey, Long]](Map.empty)
      sseConnections     <- Ref.of[IO, Map[Int, BatchedMetricsWriter.SseConnectionState]](Map.empty)

      writer = new BatchedMetricsWriter[IO, IO](
        repos.flagRepo,
        repos.telemetryRepo,
        failingRepo,
        identityXa,
        BatchedFlushMetrics.noop[IO],
        requestCounts,
        telemetryCounts,
        observedKeys,
        sseEventCounts,
        sseHeartbeatCounts,
        sseConnections,
      )

      // env 42 fails permanently, env 43 is fine
      _    <- writer.onRequest(testEnv, false)
      _    <- writer.onRequest(testEnv2, false)
      _    <- writer.flush
      log1 <- repos.requestLog.get
      _    <- writer.flush
      log2 <- repos.requestLog.get
    } yield {
      // The healthy env is persisted in the first flush, the poison entry is dropped (not retried forever)
      log1 shouldBe List(RequestBatchRecord(envId = 43, projectId = 2, orgId = 10, singleCount = 1, bulkCount = 0))
      log2 shouldBe log1
    }
  }

  it should "flush requests in deterministic (orgId, projectId, envId) order to prevent deadlocks" in {
    // Accumulate in reverse order: testEnv2 (orgId=10, projectId=2, envId=43) first,
    // then testEnv (orgId=10, projectId=1, envId=42). After flush, the repo should
    // receive them sorted by (orgId, projectId, envId), i.e. testEnv before testEnv2.
    for {
      repos  <- createRecordingRepos
      writer <- createWriter(repos)
      _      <- writer.onRequest(testEnv2, false)
      _      <- writer.onRequest(testEnv, false)
      _      <- writer.flush
      log    <- repos.requestLog.get
    } yield {
      log.length shouldBe 2
      // Should be sorted: projectId=1 (envId=42) before projectId=2 (envId=43)
      log.head.projectId shouldBe 1
      log.head.envId shouldBe 42
      log(1).projectId shouldBe 2
      log(1).envId shouldBe 43
    }
  }

  "BatchedMetricsWriter.createGeneric" should "perform final flush on resource release" in {
    for {
      repos <- createRecordingRepos
      log   <- BatchedMetricsWriter
        .createGeneric[IO, IO](
          repos.flagRepo,
          repos.telemetryRepo,
          repos.usageMetricsRepo,
          identityXa,
        )
        .use { writer =>
          writer.onRequest(testEnv, false) >>
            writer.onEvaluation(1, Set("key-a")) >>
            writer.onTelemetry(1, testTelemetry)
        } >> repos.requestLog.get
    } yield
      // The resource release should have triggered a final flush
      log should not be empty
  }
}
