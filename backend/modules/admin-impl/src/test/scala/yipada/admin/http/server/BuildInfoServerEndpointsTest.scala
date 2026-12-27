package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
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
import yipada.admin.db.SystemAdminRepo
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.BuildInfoEndpoints.VersionResponse
import yipada.test.TestSupport

class BuildInfoServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private def mockAdminRepo(isAdmin: Boolean): SystemAdminRepo[ConnectionIO] = {
    val repo = mock[SystemAdminRepo[ConnectionIO]]
    (repo.isSystemAdmin).expects(userId(1)).returning(connPure(isAdmin)).once()
    repo
  }

  private def createEndpoints(
      systemAdminRepo: SystemAdminRepo[ConnectionIO],
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): BuildInfoServerEndpoints[IO] =
    new BuildInfoServerEndpoints[IO](systemAdminRepo, security, testTransact, Some("2026-05-30T06:19:22Z"))

  private def stubBackend(endpoints: BuildInfoServerEndpoints[IO]) =
    TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getVersion)
      .backend()

  "getVersion" should "return the version and build time for a system admin" in {
    val backend = stubBackend(createEndpoints(mockAdminRepo(true)))

    authenticatedRequest
      .get(uri"http://test/api/v1/version")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[VersionResponse](response.body)
        result.isRight shouldBe true
        val body = result.toOption.get
        body.version should not be empty
        body.buildTime shouldBe Some("2026-05-30T06:19:22Z")
      }
  }

  it should "forbid a non-admin authenticated user" in {
    val backend = stubBackend(createEndpoints(mockAdminRepo(false)))

    authenticatedRequest
      .get(uri"http://test/api/v1/version")
      .send(backend)
      .asserting { response =>
        response.code.code should not be 200
        response.body should include("System admin access required")
      }
  }

  it should "not return version data when the caller is unauthenticated" in {
    // Security rejects before the admin check, so the repo is never consulted.
    val backend = stubBackend(createEndpoints(mock[SystemAdminRepo[ConnectionIO]], security = unauthenticated))

    authenticatedRequest
      .get(uri"http://test/api/v1/version")
      .send(backend)
      .asserting { response =>
        response.code.code should not be 200
        decode[VersionResponse](response.body).isRight shouldBe false
      }
  }
}
