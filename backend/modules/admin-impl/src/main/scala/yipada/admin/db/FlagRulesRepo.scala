package yipada.admin.db

import yipada.core.model.{EnvId, FeatureFlagId, FlagEnabledStatus, FlagRules, OrgId, ProjectId}

trait FlagRulesRepo[F[_]] {

  /**
   * Returns the internal flag_value_id (not an entity ID), or an error without changing anything if a rule uses a
   * segment that is not in the project.
   */
  def upsert(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
      data: FlagRules,
  ): F[Either[String, Int]]
  def getById(orgId: OrgId, projectId: ProjectId, envId: EnvId, flagId: FeatureFlagId): F[Option[FlagRules]]

  /** Get enabled status for all flag/environment pairs in a project */
  def getEnabledStatusByProject(orgId: OrgId, projectId: ProjectId): F[List[FlagEnabledStatus]]
}
