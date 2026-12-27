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
import yipada.admin.auth.{AuthMode, PasswordAuth}
import yipada.admin.db.{SystemAdminRepo, UserRepo}
import yipada.admin.http.endpoints.{SetupResponse, SetupStatusResponse}
import yipada.admin.model.*
import yipada.core.model.{Email, UserId}
import yipada.test.TestSupport

class SetupServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val newUserId = userId(1)

  private val existingUser = User(
    id = userId(1),
    data = UserData(
      externalId = None,
      authMethod = AuthMethod.Password,
      details =
        UserDetails(email = Email.fromStringUnsafe("existing@example.com"), firstName = "Existing", lastName = "User"),
    ),
  )

  // Mock PasswordAuth
  private val mockPasswordAuth: PasswordAuth[IO] = new PasswordAuth[IO] {
    override def hashPassword(plainText: String): IO[String]                 = IO.pure("hashed-password")
    override def checkPassword(plainText: String, hash: String): IO[Boolean] = IO.pure(true)
  }

  // Mock SystemAdminRepo - addSystemAdmin is a no-op
  private val mockSystemAdminRepo: SystemAdminRepo[ConnectionIO] = new SystemAdminRepo[ConnectionIO] {
    override def isSystemAdmin(userId: UserId): ConnectionIO[Boolean] = connPure(false)
    override def addSystemAdmin(userId: UserId): ConnectionIO[Unit]   = connPure(())
  }

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      userRepo: UserRepo[ConnectionIO],
      passwordAuth: PasswordAuth[IO] = mockPasswordAuth,
  ): SetupServerEndpoints[IO] =
    SetupServerEndpoints(
      userRepo,
      mockSystemAdminRepo,
      passwordAuth,
      AuthMode.Simple,
      emailEnabled = false,
      testTransact,
    )

  // ==================== status tests ====================

  "status" should "return setupRequired=true when no users exist" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (() => userRepo.list)
      .expects()
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.status)
      .backend()

    // Public endpoint - no auth header needed
    basicRequest
      .get(uri"http://test/api/v1/setup/status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SetupStatusResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.setupRequired shouldBe true
      }
  }

  it should "return setupRequired=false when users exist" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (() => userRepo.list)
      .expects()
      .returning(connPure(List(existingUser)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.status)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/setup/status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SetupStatusResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.setupRequired shouldBe false
        result.toOption.get.message should include("ready to use")
      }
  }

  // ==================== setup tests ====================

  "setup" should "create first user successfully" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    // First check if setup is required
    (() => userRepo.list)
      .expects()
      .returning(connPure(List.empty))
      .once()

    // Create user
    (userRepo.createPasswordUser)
      .expects(Email.fromStringUnsafe("admin@example.com"), "hashed-password", "Admin", "User")
      .returning(connPure(Right(newUserId)))
      .once()

    // Mark setup user as email-verified
    (userRepo.setEmailVerified)
      .expects(newUserId, true)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.setup)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/setup")
      .header("Content-Type", "application/json")
      .body("""{"email":"admin@example.com","password":"ValidPassword123!","firstName":"Admin","lastName":"User"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SetupResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.userId shouldBe newUserId
        result.toOption.get.message should include("successfully")
      }
  }

  it should "return error when users already exist" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    // Users exist - setup not required
    (() => userRepo.list)
      .expects()
      .returning(connPure(List(existingUser)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.setup)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/setup")
      .header("Content-Type", "application/json")
      .body("""{"email":"admin@example.com","password":"ValidPassword123!","firstName":"Admin","lastName":"User"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("already complete")
      }
  }

  it should "return error for weak password" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    // Setup required
    (() => userRepo.list)
      .expects()
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.setup)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/setup")
      .header("Content-Type", "application/json")
      .body("""{"email":"admin@example.com","password":"weak","firstName":"Admin","lastName":"User"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        // Password policy error
      }
  }
}
