package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.{RefreshTokenRecord, RefreshTokenRepo}
import yipada.core.model.{RefreshTokenId, UserId}

import java.time.Instant

class RefreshTokenRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends RefreshTokenRepo[ConnectionIO]
    with DoobieOps {

  override def store(userId: UserId, tokenHash: String, expiresAt: Instant): ConnectionIO[RefreshTokenId] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |INSERT INTO refresh_tokens (user_id, token_hash, expires_at, created_at)
        |VALUES ($userId, $tokenHash, $expiresAt, $now)
        """.stripMargin.update.withUniqueGeneratedKeys[RefreshTokenId]("id")
    }

  override def findValid(tokenHash: String): ConnectionIO[Option[(RefreshTokenId, UserId)]] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |SELECT id, user_id
        |FROM refresh_tokens
        |WHERE token_hash = $tokenHash
        |  AND expires_at > $now
        |  AND revoked_at IS NULL
        """.stripMargin.query[(RefreshTokenId, UserId)].option
    }

  override def findByHash(tokenHash: String): ConnectionIO[Option[RefreshTokenRecord]] =
    sql"""
      |SELECT id, user_id, expires_at, revoked_at
      |FROM refresh_tokens
      |WHERE token_hash = $tokenHash
      """.stripMargin.query[RefreshTokenRecord].option

  override def revoke(tokenId: RefreshTokenId): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |UPDATE refresh_tokens
        |SET revoked_at = $now
        |WHERE id = $tokenId AND revoked_at IS NULL
        """.stripMargin.update.run.map(_ > 0)
    }

  override def revokeAllForUser(userId: UserId): ConnectionIO[Unit] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |UPDATE refresh_tokens
        |SET revoked_at = $now
        |WHERE user_id = $userId AND revoked_at IS NULL
        """.stripMargin.update.run.void
    }

  override def deleteAllForUser(userId: UserId): ConnectionIO[Unit] =
    sql"DELETE FROM refresh_tokens WHERE user_id = $userId".update.run.void

  override def deleteExpired(): ConnectionIO[Int] =
    clock.realTimeInstant.flatMap { now =>
      sql"""
        |DELETE FROM refresh_tokens
        |WHERE expires_at < $now OR revoked_at IS NOT NULL
        """.stripMargin.update.run
    }
}
