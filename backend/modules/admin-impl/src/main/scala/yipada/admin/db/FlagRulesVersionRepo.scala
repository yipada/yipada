package yipada.admin.db

import yipada.admin.model.FlagRulesVersion
import yipada.core.model.{EnvId, FeatureFlagId, FlagRules, OrgId, ProjectId, UserId}

trait FlagRulesVersionRepo[F[_]] {

  /** Insert a new version snapshot, returns the version number */
  def insert(flagId: FeatureFlagId, envId: EnvId, snapshot: FlagRules, userId: UserId): F[Int]

  /** List versions (newest first) with total count. Empty unless flag and environment are both in the given project. */
  def list(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
      limit: Int,
      offset: Int,
  ): F[(List[FlagRulesVersion], Int)]

  /** Get a specific version. None unless flag and environment are both in the given project. */
  def get(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
      version: Int,
  ): F[Option[FlagRulesVersion]]
}
