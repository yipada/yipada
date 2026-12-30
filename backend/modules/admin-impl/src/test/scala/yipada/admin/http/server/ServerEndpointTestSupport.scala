package yipada.admin.http.server

import cats.effect.IO
import cats.~>
import org.scalatest.Assertions
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.{pure as connPure, raiseError as connRaiseError}
import sttp.client3.*
import sttp.monad.MonadError
import sttp.tapir.integ.cats.effect.CatsMonadError
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionScope, PermissionService}
import yipada.admin.db.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.AuthMethod
import yipada.core.model.{EnvId, GroupId, OrgId, ProjectId, UserId}
import yipada.test.TestSupport

import scala.collection.mutable.ListBuffer

/** Test utilities for server endpoint unit tests. */
trait ServerEndpointTestSupport {
  self: TestSupport =>

  // Common test fixtures
  val testUser: AuthenticatedUser =
    AuthenticatedUser(userId(1), None, "test@example.com", "Test", "User", AuthMethod.Password)
  val testOrgId: OrgId         = orgId(1)
  val testProjectId: ProjectId = projectId(1)
  val testEnvId: EnvId         = envId(1)

  // Monad error for IO (required for Tapir stub interpreter)
  given ioMonadError: MonadError[IO] = new CatsMonadError[IO]

  // Common request builders
  val authenticatedRequest: RequestT[Empty, String, Any] = basicRequest
    .response(asStringAlways)
    .header("Authorization", "Bearer test-token")

  val authedJsonRequest: RequestT[Empty, String, Any] =
    authenticatedRequest.header("Content-Type", "application/json")

  // Event outbox repo that does nothing (for endpoints that require it)
  val noopOutboxRepo: EventOutboxRepo[ConnectionIO] = new EventOutboxRepo[ConnectionIO] {
    override def enqueue(event: OutboxEventWrite): ConnectionIO[Long]            = connPure(1L)
    override def claimPendingFanout(limit: Int): ConnectionIO[List[OutboxEvent]] = connPure(Nil)
    override def markFannedOut(id: Long): ConnectionIO[Unit]                     = connPure(())
    override def markFanoutFailed(id: Long, error: String, nextAttemptAt: java.time.Instant): ConnectionIO[Unit] =
      connPure(())
  }

  /** Read-only group permissions: what each group grants, and which groups the caller is in. */
  class StubGroupPermissionRepo(
      granted: Map[GroupId, List[(Action, PermissionScope)]] = Map.empty,
      callerGroups: List[GroupId] = Nil,
  ) extends GroupPermissionRepo[ConnectionIO] {
    private def readOnly[A]: ConnectionIO[A] =
      connRaiseError(new UnsupportedOperationException("Group permissions must not be changed"))

    override def listGroupActions(orgId: OrgId, groupId: GroupId): ConnectionIO[List[(Action, PermissionScope)]] =
      connPure(granted.getOrElse(groupId, Nil))
    override def getUserActionsViaGroups(userId: UserId): ConnectionIO[List[(Action, PermissionScope)]] =
      connPure(callerGroups.flatMap(granted.getOrElse(_, Nil)))

    override def assignAction(o: OrgId, g: GroupId, a: Action, s: PermissionScope): ConnectionIO[Unit]       = readOnly
    override def removeAction(o: OrgId, g: GroupId, a: Action, s: PermissionScope): ConnectionIO[Boolean]    = readOnly
    override def assignActions(o: OrgId, g: GroupId, a: Set[Action], s: PermissionScope): ConnectionIO[Unit] = readOnly
    override def removeAllActionsAtScope(o: OrgId, g: GroupId, s: PermissionScope): ConnectionIO[Int]        = readOnly
    override def setActionsAtScope(o: OrgId, g: GroupId, a: Set[Action], s: PermissionScope): ConnectionIO[Unit] =
      readOnly
    override def clearAllPermissions(o: OrgId, g: GroupId): ConnectionIO[Int] = readOnly
  }

  /** The real permission checks, for a caller who is an organization member with the permissions of their groups. */
  def realPermissionChecks(
      groupPermissionRepo: GroupPermissionRepo[ConnectionIO],
      transact: ConnectionIO ~> IO,
  ): IO[PermissionChecks[IO]] = {
    val orgMemberRepo = new OrgMemberRepo[ConnectionIO] {
      override def addMember(orgId: OrgId, userId: UserId): ConnectionIO[Unit]       = connPure(())
      override def removeMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean] = connPure(true)
      override def isMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean]     = connPure(true)
      override def listByUserId(userId: UserId): ConnectionIO[List[OrgId]]           = connPure(Nil)
      override def countMembers(orgId: OrgId): ConnectionIO[Int]                     = connPure(1)
    }
    PermissionService[IO](groupPermissionRepo, orgMemberRepo, transact)
      .map(new PermissionChecks[IO](_, ScopeVerifier.allowAll[IO]))
  }

  /** Permission checks that allow all operations (bypasses scope verification). */
  def allowAllPermissions: PermissionChecks[IO] = new PermissionChecks[IO](null, ScopeVerifier.allowAll[IO]) {
    override def holdsAll(user: AuthenticatedUser, permissions: List[(Action, PermissionScope)]): IO[Boolean] =
      IO.pure(true)

    override def requireOrgPermission[A](user: AuthenticatedUser, orgId: OrgId)(action: Action.Org)(
        onAllowed: => IO[Either[ErrorResponse, A]]
    ): IO[Either[ErrorResponse, A]] = onAllowed

    override def requireProjectPermission[A](user: AuthenticatedUser, orgId: OrgId, projectId: ProjectId)(
        action: Action.Project
    )(
        onAllowed: => IO[Either[ErrorResponse, A]]
    ): IO[Either[ErrorResponse, A]] = onAllowed

    override def requireEnvPermission[A](
        user: AuthenticatedUser,
        orgId: OrgId,
        projectId: ProjectId,
        envId: EnvId,
    )(action: Action.Env)(
        onAllowed: => IO[Either[ErrorResponse, A]]
    ): IO[Either[ErrorResponse, A]] = onAllowed
  }

  /** Permission checks that deny all operations with Forbidden. */
  def denyAllPermissions: PermissionChecks[IO] = new PermissionChecks[IO](null, ScopeVerifier.allowAll[IO]) {
    override def holdsAll(user: AuthenticatedUser, permissions: List[(Action, PermissionScope)]): IO[Boolean] =
      IO.pure(false)

    override def requireOrgPermission[A](user: AuthenticatedUser, orgId: OrgId)(action: Action.Org)(
        onAllowed: => IO[Either[ErrorResponse, A]]
    ): IO[Either[ErrorResponse, A]] = IO.pure(Left(ErrorResponse("Forbidden")))

    override def requireProjectPermission[A](user: AuthenticatedUser, orgId: OrgId, projectId: ProjectId)(
        action: Action.Project
    )(
        onAllowed: => IO[Either[ErrorResponse, A]]
    ): IO[Either[ErrorResponse, A]] = IO.pure(Left(ErrorResponse("Forbidden")))

    override def requireEnvPermission[A](
        user: AuthenticatedUser,
        orgId: OrgId,
        projectId: ProjectId,
        envId: EnvId,
    )(action: Action.Env)(
        onAllowed: => IO[Either[ErrorResponse, A]]
    ): IO[Either[ErrorResponse, A]] = IO.pure(Left(ErrorResponse("Forbidden")))
  }

  /** Security logic that always authenticates with the given user. */
  def authenticatedAs(user: AuthenticatedUser): String => IO[Either[ErrorResponse, AuthenticatedUser]] =
    _ => IO.pure(Right(user))

  /** Security logic that always returns unauthorized. */
  def unauthenticated: String => IO[Either[ErrorResponse, AuthenticatedUser]] =
    _ => IO.pure(Left(ErrorResponse("Unauthorized")))
}

/**
 * Mock permission checks that records all permission check calls and can be configured
 * to allow specific actions. Use for verifying that endpoints check the correct permissions.
 *
 * Example:
 * {{{
 * val mockPerms = MockPermissionChecks().allowing(Action.Project.Read)
 * // ... make request ...
 * mockPerms.verifyChecked(Action.Project.Read)
 * }}}
 */
class MockPermissionChecks private (
    allowedOrgActions: Set[Action.Org],
    allowedProjectActions: Set[Action.Project],
    allowedEnvActions: Set[Action.Env],
) extends PermissionChecks[IO](null, ScopeVerifier.allowAll[IO])
    with Assertions {

  /** Recorded permission check calls. */
  case class PermissionCheck(
      action: Action,
      orgId: OrgId,
      projectId: Option[ProjectId],
      envId: Option[EnvId],
  )

  private val _checks: ListBuffer[PermissionCheck] = ListBuffer.empty

  /** All recorded permission checks. */
  def checks: List[PermissionCheck] = _checks.toList

  override def holdsAll(user: AuthenticatedUser, permissions: List[(Action, PermissionScope)]): IO[Boolean] =
    IO.pure(permissions.map(_._1).forall {
      case a: Action.Org     => allowedOrgActions.contains(a)
      case a: Action.Project => allowedProjectActions.contains(a)
      case a: Action.Env     => allowedEnvActions.contains(a)
    })

  override def requireOrgPermission[A](user: AuthenticatedUser, orgId: OrgId)(action: Action.Org)(
      onAllowed: => IO[Either[ErrorResponse, A]]
  ): IO[Either[ErrorResponse, A]] =
    IO.delay {
      _checks += PermissionCheck(action, orgId, None, None)
    } >> {
      if allowedOrgActions.contains(action) then onAllowed
      else IO.pure(Left(ErrorResponse("Forbidden")))
    }

  override def requireProjectPermission[A](user: AuthenticatedUser, orgId: OrgId, projectId: ProjectId)(
      action: Action.Project
  )(
      onAllowed: => IO[Either[ErrorResponse, A]]
  ): IO[Either[ErrorResponse, A]] =
    IO.delay {
      _checks += PermissionCheck(action, orgId, Some(projectId), None)
    } >> {
      if allowedProjectActions.contains(action) then onAllowed
      else IO.pure(Left(ErrorResponse("Forbidden")))
    }

  override def requireEnvPermission[A](
      user: AuthenticatedUser,
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
  )(action: Action.Env)(
      onAllowed: => IO[Either[ErrorResponse, A]]
  ): IO[Either[ErrorResponse, A]] =
    IO.delay {
      _checks += PermissionCheck(action, orgId, Some(projectId), Some(envId))
    } >> {
      if allowedEnvActions.contains(action) then onAllowed
      else IO.pure(Left(ErrorResponse("Forbidden")))
    }

  // Verification methods

  /** Assert that a specific action was checked. */
  def verifyChecked(action: Action): org.scalatest.Assertion =
    assert(
      _checks.exists(_.action == action),
      s"Expected action $action to be checked, but was not. Checks: ${_checks.toList}",
    )

  /** Assert that a specific project action was checked with the given scope. */
  def verifyChecked(action: Action.Project, orgId: OrgId, projectId: ProjectId): org.scalatest.Assertion =
    assert(
      _checks.exists(c => c.action == action && c.orgId == orgId && c.projectId.contains(projectId)),
      s"Expected action $action at org=$orgId project=$projectId, but was not found. Checks: ${_checks.toList}",
    )

  /** Assert that no permission checks were made. */
  def verifyNoChecks(): org.scalatest.Assertion =
    assert(_checks.isEmpty, s"Expected no permission checks, but found: ${_checks.toList}")

  /** Clear recorded checks for reuse. */
  def reset(): Unit = _checks.clear()
}

object MockPermissionChecks {

  /** Create a new MockPermissionChecks with no allowed actions (denies all). */
  def apply(): MockPermissionChecks =
    new MockPermissionChecks(Set.empty, Set.empty, Set.empty)

  /** Create MockPermissionChecks allowing specific actions. */
  def allowing(actions: Action*): MockPermissionChecks = {
    val orgActions     = actions.collect { case a: Action.Org => a }.toSet
    val projectActions = actions.collect { case a: Action.Project => a }.toSet
    val envActions     = actions.collect { case a: Action.Env => a }.toSet
    new MockPermissionChecks(orgActions, projectActions, envActions)
  }
}
