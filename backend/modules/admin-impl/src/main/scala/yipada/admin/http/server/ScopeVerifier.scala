package yipada.admin.http.server

import cats.effect.Async
import cats.~>
import org.typelevel.doobie.ConnectionIO
import yipada.admin.db.{EnvironmentRepo, ProjectRepo}
import yipada.core.model.{EnvId, OrgId, ProjectId}

/**
 * Verifies that resources belong to the claimed parent scope.
 *
 * This prevents authorization bypass attacks where a user with access to org-A
 * tries to access resources from org-B by manipulating URL parameters.
 */
trait ScopeVerifier[F[_]] {

  /** Verify that projectId belongs to orgId */
  def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): F[Boolean]

  /** Verify full hierarchy: env belongs to project which belongs to org (single query) */
  def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Boolean]
}

object ScopeVerifier {

  def apply[F[_]](
      projectRepo: ProjectRepo[ConnectionIO],
      envRepo: EnvironmentRepo[ConnectionIO],
      transact: ConnectionIO ~> F,
  ): ScopeVerifier[F] = new ScopeVerifier[F] {

    override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): F[Boolean] =
      transact(projectRepo.existsInOrg(orgId, projectId))

    override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Boolean] =
      transact(envRepo.existsInOrgAndProject(orgId, projectId, envId))
  }

  /** ScopeVerifier that allows all scopes - for testing purposes only. */
  def allowAll[F[_]: Async]: ScopeVerifier[F] = new ScopeVerifier[F] {
    override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): F[Boolean] =
      Async[F].pure(true)
    override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Boolean] =
      Async[F].pure(true)
  }
}
