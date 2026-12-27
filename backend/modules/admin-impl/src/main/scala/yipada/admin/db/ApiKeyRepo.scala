package yipada.admin.db

import yipada.admin.model.{ApiKey, ApiKeyData}
import yipada.core.model.{ApiKeyId, EnvId, OrgId, ProjectId}

import java.time.Instant

/** Rotation result containing the new and old key info */
case class RotationResult(
    newKeyId: ApiKeyId,
    newToken: String,
    newTokenPrefix: String,
    oldKeyValidUntil: Instant,
)

/** Abort rotation result */
case class AbortRotationResult(
    success: Boolean,
    newKeyWasUsed: Boolean, // Warning if the new key was already used
)

trait ApiKeyRepo[F[_]] {

  /** Create the initial API key for an environment (used during environment creation) */
  def createInitialKey(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      apiKeyData: ApiKeyData,
  ): F[Either[String, ApiKeyId]]

  /** Get the primary API key for an environment */
  def getPrimaryKey(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Option[ApiKey]]

  /** Get the rotating-out key (if any) for an environment */
  def getRotatingOutKey(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Option[ApiKey]]

  /** Rotate the API key - creates new key, marks old as rotating-out */
  def rotate(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      newToken: String,
      newTokenPrefix: String,
      leewayHours: Int,
  ): F[Either[String, RotationResult]]

  /** Abort an in-progress rotation - deletes new key, restores old key as primary */
  def abortRotation(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Either[String, AbortRotationResult]]

  /** Complete rotation immediately - deletes the old rotating-out key */
  def completeRotation(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Either[String, Unit]]

  /** Clean up expired rotating-out keys (called during rotation) */
  def cleanupExpiredKeys(envId: EnvId): F[Int]

  /** List all keys for an environment (primary + rotating-out if exists) - for backwards compatibility */
  def list(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[List[ApiKey]]
}
