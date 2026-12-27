package yipada.admin.db

import yipada.admin.model.{User, UserDetails}
import yipada.core.model.{Email, UserId}

trait UserRepo[F[_]] {
  // Lookups
  def getById(id: UserId): F[Option[User]]
  def findByEmail(email: Email): F[Option[User]]
  def findByExternalId(externalId: String): F[Option[User]]
  def list: F[List[User]]

  // OIDC user management
  def upsertFromOidc(externalId: String, email: Email, firstName: String, lastName: String): F[UserId]

  // Password user management
  def createPasswordUser(
      email: Email,
      passwordHash: String,
      firstName: String,
      lastName: String,
  ): F[Either[String, UserId]]
  def getPasswordHash(userId: UserId): F[Option[String]]
  def setPasswordHash(userId: UserId, passwordHash: String): F[Boolean]

  /**
   * Set a password hash and switch the account to password auth. Used when an OAuth-only
   * user adds a password (flips `auth_method` to `password`) and when a password user
   * changes theirs (no-op on `auth_method`). Returns false only if the user does not exist.
   */
  def setPasswordAndEnable(userId: UserId, passwordHash: String): F[Boolean]

  // Updates
  def updateDetails(id: UserId, data: UserDetails): F[Either[String, Int]]
  def delete(id: UserId): F[Boolean]

  // Email verification
  def isEmailVerified(userId: UserId): F[Boolean]
  def setEmailVerified(userId: UserId, verified: Boolean): F[Boolean]

  // Last active tracking
  def updateLastActive(userId: UserId): F[Unit]
}
