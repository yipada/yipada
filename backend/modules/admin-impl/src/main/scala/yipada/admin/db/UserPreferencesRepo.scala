package yipada.admin.db

import yipada.admin.model.{Theme, UserPreferences}
import yipada.core.model.UserId

trait UserPreferencesRepo[F[_]] {
  def get(userId: UserId): F[Option[UserPreferences]]
  def upsert(userId: UserId, theme: Theme): F[Unit]
}
