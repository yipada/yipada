package yipada.admin.db

import yipada.core.model.UserId

import java.time.Instant

/** Device authorization codes for CLI authentication flow. */
case class DeviceCode(
    id: Int,
    deviceCode: String,
    userCode: String,
    userId: Option[UserId],
    createdAt: Instant,
    expiresAt: Instant,
    authorizedAt: Option[Instant],
    polledAt: Option[Instant],
)

trait DeviceCodeRepo[F[_]] {

  /** Create a new device code pair. Returns (deviceCode, userCode). */
  def create(deviceCode: String, userCode: String, expiresAt: Instant): F[(String, String)]

  /** Find a pending device code by its device code (for polling). */
  def findByDeviceCode(deviceCode: String): F[Option[DeviceCode]]

  /** Find a pending device code by its user code (for authorization). */
  def findByUserCode(userCode: String): F[Option[DeviceCode]]

  /** Authorize a device code with a user ID. */
  def authorize(userCode: String, userId: UserId): F[Boolean]

  /** Update the polled_at timestamp. */
  def markPolled(deviceCode: String): F[Unit]

  /** Use up an authorized device code. Returns false if it has expired, isn't authorized or was already used. */
  def consume(deviceCode: String): F[Boolean]

  /** Delete expired or completed device codes. */
  def deleteExpired(): F[Int]
}
