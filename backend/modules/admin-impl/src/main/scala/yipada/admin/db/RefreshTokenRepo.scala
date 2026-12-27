package yipada.admin.db

import yipada.core.model.{RefreshTokenId, UserId}

import java.time.Instant

case class RefreshTokenRecord(
    id: RefreshTokenId,
    userId: UserId,
    expiresAt: Instant,
    revokedAt: Option[Instant],
)

trait RefreshTokenRepo[F[_]] {
  def store(userId: UserId, tokenHash: String, expiresAt: Instant): F[RefreshTokenId]
  def findByHash(tokenHash: String): F[Option[RefreshTokenRecord]]
  def findValid(tokenHash: String): F[Option[(RefreshTokenId, UserId)]] // (tokenId, userId)
  def revoke(tokenId: RefreshTokenId): F[Boolean]
  def revokeAllForUser(userId: UserId): F[Unit]
  def deleteAllForUser(userId: UserId): F[Unit]
  def deleteExpired(): F[Int]
}
