package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.{DeviceCode, DeviceCodeRepo}
import yipada.core.model.UserId

import java.time.Instant

class DeviceCodeRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends DeviceCodeRepo[ConnectionIO]
    with DoobieOps {

  override def create(deviceCode: String, userCode: String, expiresAt: Instant): ConnectionIO[(String, String)] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |INSERT INTO device_codes (device_code, user_code, created_at, expires_at)
        |VALUES ($deviceCode, $userCode, $now, $expiresAt)
        """.stripMargin.update.run.as((deviceCode, userCode))
    }

  override def findByDeviceCode(deviceCode: String): ConnectionIO[Option[DeviceCode]] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |SELECT id, device_code, user_code, user_id, created_at, expires_at, authorized_at, polled_at
        |FROM device_codes
        |WHERE device_code = $deviceCode
        |  AND expires_at > $now
        """.stripMargin.query[DeviceCode].option
    }

  override def findByUserCode(userCode: String): ConnectionIO[Option[DeviceCode]] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |SELECT id, device_code, user_code, user_id, created_at, expires_at, authorized_at, polled_at
        |FROM device_codes
        |WHERE user_code = $userCode
        |  AND expires_at > $now
        |  AND authorized_at IS NULL
        """.stripMargin.query[DeviceCode].option
    }

  override def authorize(userCode: String, userId: UserId): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |UPDATE device_codes
        |SET user_id = $userId, authorized_at = $now
        |WHERE user_code = $userCode
        |  AND expires_at > $now
        |  AND authorized_at IS NULL
        """.stripMargin.update.run.map(_ > 0)
    }

  override def markPolled(deviceCode: String): ConnectionIO[Unit] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |UPDATE device_codes
        |SET polled_at = $now
        |WHERE device_code = $deviceCode
        """.stripMargin.update.run.void
    }

  override def consume(deviceCode: String): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |DELETE FROM device_codes
        |WHERE device_code = $deviceCode
        |  AND expires_at > $now
        |  AND authorized_at IS NOT NULL
        """.stripMargin.update.run.map(_ > 0)
    }

  override def deleteExpired(): ConnectionIO[Int] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |DELETE FROM device_codes
        |WHERE expires_at < $now
        """.stripMargin.update.run
    }
}
