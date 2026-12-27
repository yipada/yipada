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
import yipada.admin.auth.Action
import yipada.admin.db.ContextKeySuggestionsRepo
import yipada.admin.http.ContextKeySuggestion
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.test.TestSupport

import java.time.Instant

class ContextKeyServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private val testSuggestion = ContextKeySuggestion("user-id", Instant.parse("2025-01-01T00:00:00Z"))

  private def createEndpoints(
      repo: ContextKeySuggestionsRepo[ConnectionIO],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): ContextKeyServerEndpoints[IO] =
    ContextKeyServerEndpoints(repo, permissions, security, testTransact)

  // ==================== listSuggestions tests ====================

  "listSuggestions" should "return suggestions for valid project" in {
    val repo = mock[ContextKeySuggestionsRepo[ConnectionIO]]
    (repo.getSuggestions)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List(testSuggestion)))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSuggestions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/context-keys")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[ContextKeySuggestion]](response.body)
        result shouldBe Right(List(testSuggestion))
      }
  }

  it should "return empty list when no suggestions exist" in {
    val repo = mock[ContextKeySuggestionsRepo[ConnectionIO]]
    (repo.getSuggestions)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSuggestions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/context-keys")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[ContextKeySuggestion]](response.body)
        result shouldBe Right(List.empty)
      }
  }

  it should "return 403 when permission denied" in {
    val repo = mock[ContextKeySuggestionsRepo[ConnectionIO]]

    val endpoints = createEndpoints(repo, permissions = denyAllPermissions)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSuggestions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/context-keys")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
      }
  }

  // ==================== Permission verification tests ====================

  "listSuggestions" should "check Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val repo      = mock[ContextKeySuggestionsRepo[ConnectionIO]]
    (repo.getSuggestions)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(repo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSuggestions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/context-keys")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
        mockPerms.verifyChecked(Action.Project.Read, orgId(1), testProjectId)
      }
  }
}
