package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.Json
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
  DeliveryTask,
  EnvironmentRepo,
  EventDeliveryRepo,
  EventDestinationRepo,
  ProjectWebhook,
  ProjectWebhookWrite,
}
import yipada.admin.events.{DeliveryRetryableFailure, DeliverySuccess, EventDeliverySender, EventTypes}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.WebhookEndpoints.{
  WebhookAbortRotationResponse,
  WebhookCompleteRotationResponse,
  WebhookResponse,
  WebhookSecretResponse,
  WebhookTestResponse,
}
import yipada.core.db.RepositoryError
import yipada.test.TestSupport

import java.time.Instant

class WebhookServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private val now = Instant.parse("2026-02-16T20:00:00Z")

  private def webhookConfig(url: String, headers: Map[String, String]): String =
    Json
      .obj(
        "url"     -> url.asJson,
        "headers" -> headers.asJson,
      )
      .noSpaces

  private def projectWebhook(
      id: Int = 1,
      name: String = "Build Notifier",
      environment: Option[yipada.core.model.EnvId] = Option.empty[yipada.core.model.EnvId],
      secretPrevious: Option[String] = None,
      oldSecretValidUntil: Option[Instant] = None,
  ): ProjectWebhook =
    ProjectWebhook(
      id = id,
      orgId = testOrgId,
      projectId = testProjectId,
      environmentId = environment,
      name = name,
      configJson = webhookConfig("https://example.test/webhook", Map("X-Test" -> "1")),
      enabled = true,
      secretCurrent = "secret-value",
      secretPrevious = secretPrevious,
      oldSecretValidUntil = oldSecretValidUntil,
      disabledBySystem = false,
      disabledReason = None,
      disabledAt = None,
      timeoutMs = 5000,
      maxAttempts = Some(8),
      eventTypes = List(EventTypes.FlagCreated, EventTypes.FlagUpdated),
      createdAt = now,
      updatedAt = now,
    )

  private def createEndpoints(
      repo: EventDestinationRepo[ConnectionIO],
      deliveryRepo: EventDeliveryRepo[ConnectionIO] = mock[EventDeliveryRepo[ConnectionIO]],
      environmentRepo: EnvironmentRepo[ConnectionIO] = mock[EnvironmentRepo[ConnectionIO]],
      eventDeliverySender: EventDeliverySender[IO] = new EventDeliverySender[IO] {
        override def send(task: yipada.admin.db.DeliveryTask): IO[yipada.admin.events.DeliveryResult] =
          IO.pure(DeliverySuccess(200))
      },
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
      allowLocalUrls: Boolean = false,
  ): WebhookServerEndpoints[IO] =
    new WebhookServerEndpoints[IO](
      repo = repo,
      deliveryRepo = deliveryRepo,
      environmentRepo = environmentRepo,
      eventDeliverySender = eventDeliverySender,
      permissionChecks = permissions,
      securityLogic = security,
      transact = testTransact,
      allowLocalUrls = allowLocalUrls,
    )

  "listProjectWebhooks" should "return webhook list for a project" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]
    (repo.listProjectWebhooks)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List(projectWebhook())))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listProjectWebhooks)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[List[WebhookResponse]](response.body)
        decoded.isRight shouldBe true
        val first = decoded.toOption.get.head
        first.name shouldBe "Build Notifier"
        first.url shouldBe "https://example.test/webhook"
        first.headers shouldBe Map("X-Test" -> "1")
        first.eventTypes should contain(EventTypes.FlagCreated)
      }
  }

  it should "check Project.Manage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Manage)
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    (repo.listProjectWebhooks)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(repo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listProjectWebhooks)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Manage, testOrgId, testProjectId)
      }
  }

  "getProjectWebhook" should "return not found when webhook does not exist" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]
    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 99)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectWebhook)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/webhooks/99")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  "createProjectWebhook" should "create webhook and return created payload" in {
    val repo          = mock[EventDestinationRepo[ConnectionIO]]
    val capturedWrite = CaptureOne[ProjectWebhookWrite]()

    (repo.createProjectWebhook)
      .expects(testOrgId, capture(capturedWrite))
      .returning(connPure(Right(10)))
      .once()

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 10)
      .returning(connPure(Some(projectWebhook(id = 10))))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body(
        """{
          |  "name":"Build Notifier",
          |  "url":"https://example.test/webhook",
          |  "headers":{"X-Test":"1"},
          |  "eventTypes":["flag.created","flag.updated"],
          |  "enabled":true,
          |  "timeoutMs":5000,
          |  "maxAttempts":8
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        val decoded = decode[WebhookResponse](response.body)
        decoded.isRight shouldBe true
        decoded.toOption.get.id shouldBe 10
        capturedWrite.value.secretCurrent should startWith("whsec_")
        capturedWrite.value.secretCurrent.length should be > "whsec_".length
      }
  }

  it should "validate environment filter belongs to project before create" in {
    val repo            = mock[EventDestinationRepo[ConnectionIO]]
    val environmentRepo = mock[EnvironmentRepo[ConnectionIO]]

    (environmentRepo.existsInOrgAndProject)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(false))
      .once()

    val endpoints = createEndpoints(repo, environmentRepo = environmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body(
        """{
          |  "name":"Env Webhook",
          |  "url":"https://example.test/env",
          |  "eventTypes":["flag.updated"],
          |  "environmentId":1
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Environment not found")
      }
  }

  it should "map duplicate name on create to user-facing error" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    (repo.createProjectWebhook)
      .expects(testOrgId, *)
      .returning(connPure(Left(RepositoryError.UniqueConstraintViolation("duplicate"))))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body(
        """{
          |  "name":"Build Notifier",
          |  "url":"https://example.test/webhook",
          |  "eventTypes":["flag.updated"]
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  it should "reject unknown event types on create" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body(
        """{
          |  "name":"Build Notifier",
          |  "url":"https://example.test/webhook",
          |  "eventTypes":["flag.updated","custom.event"]
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
      }
  }

  it should "reject URL without scheme" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"example.com/webhook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url must include a scheme")
      }
  }

  it should "reject non-http scheme" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"ftp://example.com/webhook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url scheme must be http or https")
      }
  }

  it should "reject localhost URL" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://localhost:8080/webhook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "allow localhost URL when allowLocalUrls is true" in {
    val repo          = mock[EventDestinationRepo[ConnectionIO]]
    val capturedWrite = CaptureOne[ProjectWebhookWrite]()

    (repo.createProjectWebhook)
      .expects(testOrgId, capture(capturedWrite))
      .returning(connPure(Right(10)))
      .once()

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 10)
      .returning(connPure(Some(projectWebhook(id = 10))))
      .once()

    val endpoints = createEndpoints(repo, allowLocalUrls = true)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body(
        """{
          |  "name":"Local Hook",
          |  "url":"http://localhost:3000/hook",
          |  "eventTypes":["flag.created"]
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        val decoded = decode[WebhookResponse](response.body)
        decoded.isRight shouldBe true
      }
  }

  it should "reject metadata.google.internal URL" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://metadata.google.internal/","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject .internal domain URL" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://myservice.internal/hook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject .local domain URL" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://myservice.local/webhook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject loopback IP 127.0.0.1" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://127.0.0.1:8080/webhook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject private IP 192.168.x.x" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://192.168.1.1/webhook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject private IP 10.x.x.x" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://10.0.0.1/webhook","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject link-local IP 169.254.x.x" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://169.254.169.254/latest/meta-data/","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject malformed URL" in {
    val repo      = mock[EventDestinationRepo[ConnectionIO]]
    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProjectWebhook)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks")
      .body("""{"name":"W","url":"http://[invalid","eventTypes":["flag.created"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url is not a valid URL")
      }
  }

  // ==================== Plan gate tests ====================

  "updateProjectWebhook" should "update webhook successfully" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    (repo.updateProjectWebhook)
      .expects(testOrgId, testProjectId, 1, *)
      .returning(connPure(Right(true)))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateProjectWebhook)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1")
      .body(
        """{
          |  "name":"Build Notifier Updated",
          |  "url":"https://example.test/new",
          |  "headers":{"X-Env":"prod"},
          |  "eventTypes":["flag.updated"],
          |  "enabled":false,
          |  "timeoutMs":7000,
          |  "maxAttempts":10
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "reject localhost URL on update" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]
    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateProjectWebhook)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1")
      .body("""{"name":"W","url":"http://localhost/webhook","eventTypes":["flag.updated"]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject empty signingSecret on update when provided" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]
    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateProjectWebhook)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1")
      .body(
        """{
          |  "name":"Build Notifier",
          |  "url":"https://example.test/webhook",
          |  "eventTypes":["flag.updated"],
          |  "signingSecret":""
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("signingSecret cannot be empty")
      }
  }

  "rotateProjectWebhookSecret" should "rotate and return a new secret" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    (repo.rotateProjectWebhookSecret)
      .expects(testOrgId, testProjectId, 1, *, 24)
      .returning(connPure(Right(true)))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rotateProjectWebhookSecret)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/signing-secret/rotate")
      .body("""{"leewayHours":24}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookSecretResponse](response.body)
        decoded.isRight shouldBe true
        decoded.toOption.get.signingSecret should startWith("whsec_")
        decoded.toOption.get.rotation should not be empty
      }
  }

  "getProjectWebhookSecret" should "return the current secret for a webhook" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectWebhookSecret)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/signing-secret")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookSecretResponse](response.body)
        decoded.isRight shouldBe true
        decoded.toOption.get.signingSecret shouldBe "secret-value"
        decoded.toOption.get.rotation shouldBe empty
      }
  }

  "abortProjectWebhookSecretRotation" should "restore previous secret when rotation is active" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(
        connPure(
          Some(
            projectWebhook(
              id = 1,
              secretPrevious = Some("old-secret"),
              oldSecretValidUntil = Some(Instant.now().plusSeconds(60)),
            )
          )
        )
      )
      .once()

    (repo.abortProjectWebhookSecretRotation)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Right(true)))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.abortProjectWebhookSecretRotation)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/signing-secret/abort-rotation")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookAbortRotationResponse](response.body)
        decoded.isRight shouldBe true
        decoded.toOption.get.success shouldBe true
      }
  }

  "completeProjectWebhookSecretRotation" should "revoke old secret immediately when rotation is active" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(
        connPure(
          Some(
            projectWebhook(
              id = 1,
              secretPrevious = Some("old-secret"),
              oldSecretValidUntil = Some(Instant.now().plusSeconds(60)),
            )
          )
        )
      )
      .once()

    (repo.completeProjectWebhookSecretRotation)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Right(true)))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.completeProjectWebhookSecretRotation)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/signing-secret/complete-rotation")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookCompleteRotationResponse](response.body)
        decoded.isRight shouldBe true
        decoded.toOption.get.success shouldBe true
      }
  }

  "testProjectWebhook" should "send test ping and return delivery result" in {
    val repo   = mock[EventDestinationRepo[ConnectionIO]]
    val sender = mock[EventDeliverySender[IO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    (sender.send)
      .expects(*)
      .returning(IO.pure(DeliverySuccess(202)))
      .once()

    val endpoints = createEndpoints(repo, eventDeliverySender = sender)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.testProjectWebhook)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/test")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookTestResponse](response.body)
        decoded.isRight shouldBe true
        val payload = decoded.toOption.get
        payload.success shouldBe true
        payload.result shouldBe "success"
        payload.statusCode shouldBe Some(202)
      }
  }

  it should "surface retryable failures from test ping" in {
    val repo   = mock[EventDestinationRepo[ConnectionIO]]
    val sender = mock[EventDeliverySender[IO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    (sender.send)
      .expects(*)
      .returning(IO.pure(DeliveryRetryableFailure(Some(429), "HTTP 429")))
      .once()

    val endpoints = createEndpoints(repo, eventDeliverySender = sender)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.testProjectWebhook)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/test")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookTestResponse](response.body)
        decoded.isRight shouldBe true
        val payload = decoded.toOption.get
        payload.success shouldBe false
        payload.result shouldBe "retryable_failure"
        payload.statusCode shouldBe Some(429)
      }
  }

  "testProjectWebhookDraft" should "send test ping using request payload without saved webhook" in {
    val repo   = mock[EventDestinationRepo[ConnectionIO]]
    val sender = mock[EventDeliverySender[IO]]

    (sender.send)
      .expects(where { (task: DeliveryTask) =>
        task.secretCurrent == "whsec_123"
      })
      .returning(IO.pure(DeliverySuccess(200)))
      .once()

    val endpoints = createEndpoints(repo, eventDeliverySender = sender)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.testProjectWebhookDraft)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/test")
      .body(
        """{
          |  "url":"https://example.test/draft",
          |  "headers":{"X-Test":"1"},
          |  "timeoutMs":4500,
          |  "signingSecret":"whsec_123"
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookTestResponse](response.body)
        decoded.isRight shouldBe true
        decoded.toOption.get.success shouldBe true
      }
  }

  it should "generate draft signing secret when none is provided" in {
    val repo   = mock[EventDestinationRepo[ConnectionIO]]
    val sender = mock[EventDeliverySender[IO]]

    (sender.send)
      .expects(where { (task: DeliveryTask) =>
        task.secretCurrent.startsWith("whsec_")
      })
      .returning(IO.pure(DeliverySuccess(200)))
      .once()

    val endpoints = createEndpoints(repo, eventDeliverySender = sender)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.testProjectWebhookDraft)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/test")
      .body(
        """{
          |  "url":"https://example.test/draft",
          |  "headers":{"X-Test":"1"},
          |  "timeoutMs":4500
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val decoded = decode[WebhookTestResponse](response.body)
        decoded.isRight shouldBe true
        decoded.toOption.get.success shouldBe true
      }
  }

  it should "validate url and signingSecret when provided for draft test" in {
    val repo   = mock[EventDestinationRepo[ConnectionIO]]
    val sender = mock[EventDeliverySender[IO]]

    val endpoints = createEndpoints(repo, eventDeliverySender = sender)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.testProjectWebhookDraft)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/test")
      .body(
        """{
          |  "url":"",
          |  "signingSecret":""
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url cannot be empty")
      }
  }

  it should "reject private IP on draft test" in {
    val repo   = mock[EventDestinationRepo[ConnectionIO]]
    val sender = mock[EventDeliverySender[IO]]

    val endpoints = createEndpoints(repo, eventDeliverySender = sender)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.testProjectWebhookDraft)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/test")
      .body("""{"url":"http://10.0.0.1/webhook","signingSecret":"whsec_123"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("url host is not allowed")
      }
  }

  it should "reject empty signingSecret when provided for draft test" in {
    val repo   = mock[EventDestinationRepo[ConnectionIO]]
    val sender = mock[EventDeliverySender[IO]]

    val endpoints = createEndpoints(repo, eventDeliverySender = sender)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.testProjectWebhookDraft)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/webhooks/test")
      .body(
        """{
          |  "url":"https://example.test/draft",
          |  "signingSecret":""
          |}""".stripMargin
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("signingSecret cannot be empty")
      }
  }

  "listWebhookDeliveries" should "validate pagination bounds" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listWebhookDeliveries)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/deliveries?limit=0")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("limit must be > 0")
      }
  }

  it should "validate non-negative offset" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listWebhookDeliveries)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/deliveries?offset=-1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("offset must be >= 0")
      }
  }

  "listWebhookDeliveryAttempts" should "scope attempt lookups to the requested webhook" in {
    val repo         = mock[EventDestinationRepo[ConnectionIO]]
    val deliveryRepo = mock[EventDeliveryRepo[ConnectionIO]]

    (repo.getProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(Some(projectWebhook(id = 1))))
      .once()

    (deliveryRepo.listAttemptsForDelivery)
      .expects(123L, 1)
      .returning(connPure(Nil))
      .once()

    val endpoints = createEndpoints(repo, deliveryRepo = deliveryRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listWebhookDeliveryAttempts)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1/deliveries/123/attempts")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  "deleteProjectWebhook" should "delete webhook when it exists" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]
    (repo.deleteProjectWebhook)
      .expects(testOrgId, testProjectId, 1)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteProjectWebhook)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/webhooks/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }
}
