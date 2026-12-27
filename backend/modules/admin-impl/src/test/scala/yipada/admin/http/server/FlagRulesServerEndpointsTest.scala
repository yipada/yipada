package yipada.admin.http.server

import cats.data.NonEmptyList
import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
import io.circe.syntax.*
import org.scalamock.matchers.ArgCapture.CaptureOne
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import sttp.client3.*
import sttp.client3.testing.SttpBackendStub
import sttp.monad.MonadError
import sttp.tapir.server.stub.TapirStubInterpreter
import yipada.admin.DbSupport
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.{
  AuditLogRepo,
  EventOutboxRepo,
  FeatureFlagRepo,
  FlagRulesRepo,
  FlagRulesVersionRepo,
  OutboxEventWrite,
  SegmentRepo,
}
import yipada.admin.events.EventTypes
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.{
  EnvId,
  FeatureFlag,
  FeatureFlagData,
  FeatureFlagId,
  FlagEnabledStatus,
  FlagRules,
  FlagValueType,
  MatchCondition,
  MatchRule,
  MatchType,
  OrgId,
  ProjectId,
  RuleCondition,
  UserId,
}
import yipada.test.TestSupport

class FlagRulesServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testFlagId    = featureFlagId(1)
  private val testFlagData  = FeatureFlagData(testKey("test-flag"), "Test Flag", None, FlagValueType.Boolean)
  private val testFlag      = FeatureFlag(testFlagId, testFlagData)
  private val testFlagRules = FlagRules(
    enabled = true,
    defaultValue = "off",
    matchRules = Seq(
      MatchRule(
        RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("country", "US", MatchType.Equals))),
        "on",
      )
    ),
    variants = None,
  )

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      flagRulesRepo: FlagRulesRepo[ConnectionIO],
      flagRepo: FeatureFlagRepo[ConnectionIO] = mock[FeatureFlagRepo[ConnectionIO]],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      versionRepo: FlagRulesVersionRepo[ConnectionIO] = mock[FlagRulesVersionRepo[ConnectionIO]],
      outboxRepo: EventOutboxRepo[ConnectionIO] = mock[EventOutboxRepo[ConnectionIO]],
      segmentRepo: SegmentRepo[ConnectionIO] = mock[SegmentRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): FlagRulesServerEndpoints[IO] =
    FlagRulesServerEndpoints(
      flagRulesRepo,
      flagRepo,
      auditRepo,
      versionRepo,
      outboxRepo,
      segmentRepo,
      permissions,
      security,
      testTransact,
    )

  // ==================== getFlagRules tests ====================

  "getFlagRules" should "return flag rules when they exist" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(Some(testFlagRules)))
      .once()

    val endpoints = createEndpoints(flagRulesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getFlagRules)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val rules = decode[Option[FlagRules]](response.body)
        rules shouldBe Right(Some(testFlagRules))
      }
  }

  it should "return None when flag rules don't exist" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(flagRulesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getFlagRules)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        // Response body is empty for None
        response.body shouldBe ""
      }
  }

  // ==================== upsertFlagRules tests ====================

  "upsertFlagRules" should "create flag rules successfully" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo      = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo     = mock[AuditLogRepo[ConnectionIO]]
    val versionRepo   = mock[FlagRulesVersionRepo[ConnectionIO]]
    val outboxRepo    = mock[EventOutboxRepo[ConnectionIO]]
    val segmentRepo   = mock[SegmentRepo[ConnectionIO]]
    val capturedEvent = CaptureOne[OutboxEventWrite]()

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(None))
      .once()

    (flagRulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, testFlagRules)
      .returning(connPure(Right(1)))
      .once()

    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    (versionRepo.insert)
      .expects(testFlagId, testEnvId, testFlagRules, *)
      .returning(connPure(1))
      .once()

    (outboxRepo.enqueue)
      .expects(capture(capturedEvent))
      .returning(connPure(1L))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, flagRepo, auditRepo, versionRepo, outboxRepo, segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(testFlagRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        capturedEvent.value.eventType shouldBe EventTypes.FlagRulesCreated
      }
  }

  it should "update existing flag rules successfully" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo      = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo     = mock[AuditLogRepo[ConnectionIO]]
    val versionRepo   = mock[FlagRulesVersionRepo[ConnectionIO]]
    val outboxRepo    = mock[EventOutboxRepo[ConnectionIO]]
    val segmentRepo   = mock[SegmentRepo[ConnectionIO]]
    val capturedEvent = CaptureOne[OutboxEventWrite]()
    val updatedRules  = testFlagRules.copy(enabled = false)

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(Some(testFlagRules)))
      .once()

    (flagRulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, updatedRules)
      .returning(connPure(Right(1)))
      .once()

    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    (versionRepo.insert)
      .expects(testFlagId, testEnvId, updatedRules, *)
      .returning(connPure(2))
      .once()

    (outboxRepo.enqueue)
      .expects(capture(capturedEvent))
      .returning(connPure(1L))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, flagRepo, auditRepo, versionRepo, outboxRepo, segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(updatedRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        capturedEvent.value.eventType shouldBe EventTypes.FlagRulesUpdated
      }
  }

  it should "return error and record nothing when a rule uses an unknown segment" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo      = mock[FeatureFlagRepo[ConnectionIO]]
    val segmentRules  =
      testFlagRules.copy(matchRules = Seq(MatchRule(RuleCondition.MatchSegment(segmentId(99)), "on")))

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(None))
      .once()

    (flagRulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, segmentRules)
      .returning(connPure(Left("Segment not found")))
      .once()

    // The audit log, version and outbox mocks fail the test if they are called
    val endpoints = createEndpoints(flagRulesRepo, flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(segmentRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Segment not found")
      }
  }

  it should "return error when rule has empty return value" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo      = mock[FeatureFlagRepo[ConnectionIO]]
    val invalidRules  = FlagRules(
      enabled = true,
      defaultValue = "off",
      matchRules = Seq(
        MatchRule(
          RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("country", "US", MatchType.Equals))),
          "", // Empty return value
        )
      ),
      variants = None,
    )

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(invalidRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("return value")
      }
  }

  it should "return error when condition has empty trait key" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo      = mock[FeatureFlagRepo[ConnectionIO]]
    val invalidRules  = FlagRules(
      enabled = true,
      defaultValue = "off",
      matchRules = Seq(
        MatchRule(
          RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("", "US", MatchType.Equals))), // Empty key
          "on",
        )
      ),
      variants = None,
    )

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(invalidRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("trait key")
      }
  }

  // ==================== Boolean default auto-correction tests ====================

  it should "auto-correct boolean flag defaultValue from false to true when no rules or variants" in {
    val flagRulesRepo     = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo          = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo         = mock[AuditLogRepo[ConnectionIO]]
    val versionRepo       = mock[FlagRulesVersionRepo[ConnectionIO]]
    val outboxRepo        = mock[EventOutboxRepo[ConnectionIO]]
    val segmentRepo       = mock[SegmentRepo[ConnectionIO]]
    val capturedRules     = CaptureOne[FlagRules]()
    val booleanFalseRules = FlagRules(
      enabled = true,
      defaultValue = "false",
      matchRules = Seq.empty,
      variants = None,
    )

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag))) // testFlag is Boolean type
      .once()

    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(None))
      .once()

    (flagRulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, capture(capturedRules))
      .returning(connPure(Right(1)))
      .once()

    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    (versionRepo.insert)
      .expects(testFlagId, testEnvId, *, *)
      .returning(connPure(1))
      .once()

    (outboxRepo.enqueue)
      .expects(*)
      .returning(connPure(1L))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, flagRepo, auditRepo, versionRepo, outboxRepo, segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(booleanFalseRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        capturedRules.value.defaultValue shouldBe "true"
      }
  }

  it should "not auto-correct defaultValue for non-boolean flags" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo      = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo     = mock[AuditLogRepo[ConnectionIO]]
    val versionRepo   = mock[FlagRulesVersionRepo[ConnectionIO]]
    val outboxRepo    = mock[EventOutboxRepo[ConnectionIO]]
    val segmentRepo   = mock[SegmentRepo[ConnectionIO]]
    val capturedRules = CaptureOne[FlagRules]()
    val stringFlag    =
      FeatureFlag(testFlagId, FeatureFlagData(testKey("test-flag"), "Test Flag", None, FlagValueType.String))
    val stringRules = FlagRules(
      enabled = true,
      defaultValue = "false",
      matchRules = Seq.empty,
      variants = None,
    )

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(stringFlag)))
      .once()

    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(None))
      .once()

    (flagRulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, capture(capturedRules))
      .returning(connPure(Right(1)))
      .once()

    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    (versionRepo.insert)
      .expects(testFlagId, testEnvId, *, *)
      .returning(connPure(1))
      .once()

    (outboxRepo.enqueue)
      .expects(*)
      .returning(connPure(1L))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, flagRepo, auditRepo, versionRepo, outboxRepo, segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(stringRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        capturedRules.value.defaultValue shouldBe "false"
      }
  }

  // ==================== Plan gate tests ====================

  // ==================== getEnabledStatus tests ====================

  "getEnabledStatus" should "return enabled status for all flags in project" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val enabledStatus = List(
      FlagEnabledStatus(featureFlagId(1), envId(1), enabled = true, hasTargetingRules = false, hasRollout = false),
      FlagEnabledStatus(featureFlagId(1), envId(2), enabled = false, hasTargetingRules = true, hasRollout = false),
      FlagEnabledStatus(featureFlagId(2), envId(1), enabled = true, hasTargetingRules = false, hasRollout = true),
    )

    (flagRulesRepo.getEnabledStatusByProject)
      .expects(testOrgId, testProjectId)
      .returning(connPure(enabledStatus))
      .once()

    val endpoints = createEndpoints(flagRulesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getEnabledStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/enabled-status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[FlagEnabledStatus]](response.body)
        result shouldBe Right(enabledStatus)
      }
  }

  it should "return empty list when no flag values exist" in {
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]

    (flagRulesRepo.getEnabledStatusByProject)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(flagRulesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getEnabledStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/enabled-status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[FlagEnabledStatus]](response.body)
        result shouldBe Right(List.empty)
      }
  }

  // ==================== Permission verification tests ====================

  "getFlagRules" should "check Project.Read permission" in {
    val mockPerms     = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]

    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getFlagRules)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }

  "upsertFlagRules" should "check Env.FlagRuleManage permission" in {
    val mockPerms     = MockPermissionChecks.allowing(Action.Env.FlagRuleManage)
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]
    val flagRepo      = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo     = mock[AuditLogRepo[ConnectionIO]]
    val versionRepo   = mock[FlagRulesVersionRepo[ConnectionIO]]
    val outboxRepo    = mock[EventOutboxRepo[ConnectionIO]]
    val segmentRepo   = mock[SegmentRepo[ConnectionIO]]

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(None))
      .once()

    (flagRulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, testFlagRules)
      .returning(connPure(Right(1)))
      .once()

    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    (versionRepo.insert)
      .expects(testFlagId, testEnvId, testFlagRules, *)
      .returning(connPure(1))
      .once()

    (outboxRepo.enqueue)
      .expects(*)
      .returning(connPure(1L))
      .once()

    val endpoints =
      createEndpoints(flagRulesRepo, flagRepo, auditRepo, versionRepo, outboxRepo, segmentRepo, permissions = mockPerms)
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(testFlagRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Env.FlagRuleManage)
      }
  }

  it should "deny with only Project.Read permission" in {
    val mockPerms     = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]

    val endpoints = createEndpoints(flagRulesRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.upsertFlagRules)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules")
      .body(testFlagRules.asJson.noSpaces)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Env.FlagRuleManage)
      }
  }

  "getEnabledStatus" should "check Project.Read permission" in {
    val mockPerms     = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRulesRepo = mock[FlagRulesRepo[ConnectionIO]]

    (flagRulesRepo.getEnabledStatusByProject)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(flagRulesRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getEnabledStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/enabled-status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }
}
