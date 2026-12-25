package yipada.admin.db

import yipada.core.model.UserId

import java.time.Instant

trait SessionInvalidationRepo[F[_]] {
  def getInvalidBefore(userId: UserId): F[Option[Instant]]
  def invalidateAllForUser(userId: UserId, invalidBefore: Instant): F[Unit]
}
