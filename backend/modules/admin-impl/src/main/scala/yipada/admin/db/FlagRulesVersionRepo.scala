package yipada.admin.db

import yipada.admin.model.FlagRulesVersion
import yipada.core.model.{EnvId, FeatureFlagId, FlagRules, UserId}

trait FlagRulesVersionRepo[F[_]] {

  /** Insert a new version snapshot, returns the version number */
  def insert(flagId: FeatureFlagId, envId: EnvId, snapshot: FlagRules, userId: UserId): F[Int]

  /** List versions (newest first) with total count */
  def list(flagId: FeatureFlagId, envId: EnvId, limit: Int, offset: Int): F[(List[FlagRulesVersion], Int)]

  /** Get a specific version */
  def get(flagId: FeatureFlagId, envId: EnvId, version: Int): F[Option[FlagRulesVersion]]
}
