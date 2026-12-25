package yipada.admin.db

import yipada.core.model.UserId

trait SystemAdminRepo[F[_]] {
  def isSystemAdmin(userId: UserId): F[Boolean]
  def addSystemAdmin(userId: UserId): F[Unit]
}
