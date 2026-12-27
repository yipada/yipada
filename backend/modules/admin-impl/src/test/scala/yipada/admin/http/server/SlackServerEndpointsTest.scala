package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.client.Client
import org.http4s.headers.`Content-Type`
import org.http4s.{HttpApp, MediaType, Response}
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import sttp.client3.*
import sttp.client3.testing.SttpBackendStub
import sttp.model.headers.CookieValueWithMeta
import sttp.monad.MonadError
import sttp.tapir.server.stub.TapirStubInterpreter
import yipada.admin.DbSupport
import yipada.admin.auth.{OAuthStateService, SlackOAuthConfig, SlackOAuthService}
import yipada.admin.db.{EnvironmentRepo, EventDestinationRepo}
import yipada.admin.events.SlackIncomingWebhookSender
import yipada.admin.http.endpoints.SlackEndpoints
import yipada.test.TestSupport

class SlackServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private given Logger[IO] = NoOpLogger[IO]

  private val stateService = new OAuthStateService[IO]("test-secret-that-is-long-enough-for-hmac")

  private val slackResponse =
    """{"ok":true,"team":{"id":"T1","name":"Team"},"incoming_webhook":{"url":"https://hooks.slack.com/services/x",
      |"channel":"#general","channel_id":"C1","configuration_url":"https://slack.com/configure"}}""".stripMargin

  private val slackOAuth = SlackOAuthService[IO](
    Client.fromHttpApp(
      HttpApp.pure[IO](
        Response[IO]().withEntity(slackResponse).withContentType(`Content-Type`(MediaType.application.json))
      )
    ),
    SlackOAuthConfig("client-id", "client-secret", "http://test/api/v1/slack/oauth/callback", "http://localhost"),
  )

  private def createBackend(
      slackOAuthService: Option[SlackOAuthService[IO]],
      repo: EventDestinationRepo[ConnectionIO] = mock[EventDestinationRepo[ConnectionIO]],
  ) = {
    val endpoints = new SlackServerEndpoints[IO](
      repo,
      mock[EnvironmentRepo[ConnectionIO]],
      new SlackIncomingWebhookSender[IO](Client.fromHttpApp(HttpApp.notFound[IO])),
      allowAllPermissions,
      authenticatedAs(testUser),
      testTransact,
      slackOAuthService,
      stateService,
      "http://localhost",
      binding => CookieValueWithMeta.unsafeApply(value = binding, httpOnly = true),
    )
    TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointsRunLogic(endpoints.all)
      .backend()
  }

  private def callback(state: String, binding: Option[String]) = {
    val request = basicRequest
      .get(uri"http://test/api/v1/slack/oauth/callback?code=code&state=$state")
      .followRedirects(false)
      .response(asStringAlways)
    binding.fold(request)(request.cookie(SlackEndpoints.bindingCookieName, _))
  }

  "installSlackIntegration" should "explain that Slack is not set up when no Slack app is configured" in
    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/slack-integrations/install")
      .send(createBackend(slackOAuthService = None))
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Slack is not set up on this server")
      }

  it should "set a cookie that binds the install to the browser" in
    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/slack-integrations/install")
      .send(createBackend(Some(slackOAuth)))
      .asserting { response =>
        response.code.code shouldBe 200
        response.header("Set-Cookie").getOrElse("") should startWith(s"${SlackEndpoints.bindingCookieName}=")
      }

  private val payload = Map("org_id" -> "1", "project_id" -> "1", "user_id" -> "1")

  "slackOAuthCallback" should "create the integration in the browser that started the install" in {
    val repo = mock[EventDestinationRepo[ConnectionIO]]
    (repo.createSlackDestination).expects(*, *).returning(connPure(Right(7))).once()

    for {
      (state, binding) <- stateService.generateBoundState(payload)
      response         <- callback(state, Some(binding)).send(createBackend(Some(slackOAuth), repo))
    } yield {
      response.code.code shouldBe 302
      response.header("Location").getOrElse("") should include("/integrations/slack/7/edit")
    }
  }

  it should "not create an integration in another browser" in {
    // No expectations on the repo: nothing should be created
    for {
      (state, _)    <- stateService.generateBoundState(payload)
      (_, other)    <- stateService.generateBoundState(payload)
      noCookie      <- callback(state, None).send(createBackend(Some(slackOAuth)))
      anotherCookie <- callback(state, Some(other)).send(createBackend(Some(slackOAuth)))
    } yield {
      noCookie.header("Location").getOrElse("") should include("error=")
      anotherCookie.header("Location").getOrElse("") should include("error=")
    }
  }
}
