package yipada.admin.db

import yipada.core.model.{EnvId, FeatureFlagId, FlagEnabledStatus, FlagRules, OrgId, ProjectId}

trait FlagRulesRepo[F[_]] {

  /** Upsert returns the internal flag_value_id (not an entity ID) */
  def upsert(orgId: OrgId, projectId: ProjectId, envId: EnvId, flagId: FeatureFlagId, data: FlagRules): F[Int]
  def getById(orgId: OrgId, projectId: ProjectId, envId: EnvId, flagId: FeatureFlagId): F[Option[FlagRules]]

  /** Get enabled status for all flag/environment pairs in a project */
  def getEnabledStatusByProject(orgId: OrgId, projectId: ProjectId): F[List[FlagEnabledStatus]]
}
