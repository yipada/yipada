package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.HttpApp
import org.http4s.client.Client
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import sttp.client3.*
import sttp.client3.testing.SttpBackendStub
import sttp.monad.MonadError
import sttp.tapir.server.stub.TapirStubInterpreter
import yipada.admin.DbSupport
import yipada.admin.auth.OAuthStateService
import yipada.admin.db.{EnvironmentRepo, EventDestinationRepo}
import yipada.admin.events.SlackIncomingWebhookSender
import yipada.test.TestSupport

class SlackServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  "installSlackIntegration" should "explain that Slack is not set up when no Slack app is configured" in {
    given Logger[IO] = NoOpLogger[IO]

    val endpoints = new SlackServerEndpoints[IO](
      mock[EventDestinationRepo[ConnectionIO]],
      mock[EnvironmentRepo[ConnectionIO]],
      new SlackIncomingWebhookSender[IO](Client.fromHttpApp(HttpApp.notFound[IO])),
      allowAllPermissions,
      authenticatedAs(testUser),
      testTransact,
      slackOAuthService = None,
      new OAuthStateService[IO]("test-secret-that-is-long-enough-for-hmac"),
      "http://localhost",
    )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointsRunLogic(endpoints.all)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/slack-integrations/install")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Slack is not set up on this server")
      }
  }
}
