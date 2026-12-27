package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.UserRepo
import yipada.admin.model.{AuthMethod, User, UserData, UserDetails}
import yipada.core.model.{Email, UserId}

class UserRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO]) extends UserRepo[ConnectionIO] with DoobieOps {

  // Query to map database row to User model
  private val userQuery =
    sql"""SELECT id, external_id, auth_method, email, first_name, last_name FROM users """

  private given Read[User] = Read[(UserId, Option[String], AuthMethod, Email, String, String)].map {
    case (id, externalId, authMethod, email, firstName, lastName) =>
      User(id, UserData(externalId, authMethod, UserDetails(email, firstName, lastName)))
  }

  override def getById(id: UserId): ConnectionIO[Option[User]] =
    (userQuery ++ fr"WHERE id = $id").query[User].option

  override def findByEmail(email: Email): ConnectionIO[Option[User]] =
    (userQuery ++ fr"WHERE email = $email").query[User].option

  override def findByExternalId(externalId: String): ConnectionIO[Option[User]] =
    (userQuery ++ fr"WHERE external_id = $externalId").query[User].option

  override def list: ConnectionIO[List[User]] =
    (userQuery ++ fr"ORDER BY email").query[User].to[List]

  override def upsertFromOidc(
      externalId: String,
      email: Email,
      firstName: String,
      lastName: String,
  ): ConnectionIO[UserId] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO users (external_id, auth_method, email, first_name, last_name, created_at, updated_at)
           |VALUES ($externalId, 'oidc', $email, $firstName, $lastName, $ts, $ts)
           |ON CONFLICT (external_id) DO UPDATE SET
           |  email = EXCLUDED.email,
           |  first_name = EXCLUDED.first_name,
           |  last_name = EXCLUDED.last_name,
           |  updated_at = EXCLUDED.updated_at
           |WHERE users.auth_method = 'oidc'
           |RETURNING id""".stripMargin.query[UserId].option.flatMap {
        case Some(id) => id.pure[ConnectionIO]
        case None     =>
          // external_id is shared with other auth methods; never take over a non-OIDC account.
          new IllegalStateException("OIDC subject collides with an existing non-OIDC account")
            .raiseError[ConnectionIO, UserId]
      }
    }

  override def createPasswordUser(
      email: Email,
      passwordHash: String,
      firstName: String,
      lastName: String,
  ): ConnectionIO[Either[String, UserId]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO users (auth_method, email, password_hash, first_name, last_name, created_at, updated_at)
           |VALUES ('password', $email, $passwordHash, $firstName, $lastName, $ts, $ts)
           |RETURNING id""".stripMargin
        .query[UserId]
        .unique
        .attemptSql
        .map(_.left.map { e =>
          if e.getMessage.contains("users_email_key") then "Email already exists"
          else e.getMessage
        })
    }

  override def getPasswordHash(userId: UserId): ConnectionIO[Option[String]] =
    sql"""SELECT password_hash FROM users
         |WHERE id = $userId AND auth_method = 'password'
         """.stripMargin.query[String].option

  override def setPasswordHash(userId: UserId, passwordHash: String): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE users SET password_hash = $passwordHash, updated_at = $ts
           |WHERE id = $userId AND auth_method = 'password'
           """.stripMargin.update.run.map(_ > 0)
    }

  override def setPasswordAndEnable(userId: UserId, passwordHash: String): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { ts =>
      // Sets both columns in one statement so the V001 CHECK (auth_method != 'password'
      // OR password_hash IS NOT NULL) always holds. external_id / oauth_provider /
      // email_verified are deliberately left intact: a flipped user keeps their linked
      // OAuth identity and verified status.
      sql"""UPDATE users
           |SET password_hash = $passwordHash,
           |    auth_method   = 'password',
           |    updated_at    = $ts
           |WHERE id = $userId
           """.stripMargin.update.run.map(_ > 0)
    }

  override def updateDetails(id: UserId, details: UserDetails): ConnectionIO[Either[String, Int]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE users
           |SET email = ${details.email},
           |    first_name = ${details.firstName},
           |    last_name = ${details.lastName},
           |    updated_at = $ts
           |WHERE id = $id
           """.stripMargin.update.run.attemptSql
        .map(_.left.map { e =>
          if e.getMessage.contains("users_email_key") then "Email already exists"
          else e.getMessage
        })
    }

  override def delete(id: UserId): ConnectionIO[Boolean] =
    sql"DELETE FROM users WHERE id = $id".update.run.map(_ > 0)

  override def isEmailVerified(userId: UserId): ConnectionIO[Boolean] =
    sql"""SELECT email_verified FROM users WHERE id = $userId"""
      .query[Boolean]
      .option
      .map(_.getOrElse(false))

  override def setEmailVerified(userId: UserId, verified: Boolean): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE users SET email_verified = $verified, updated_at = $ts
           |WHERE id = $userId
           """.stripMargin.update.run.map(_ > 0)
    }

  override def updateLastActive(userId: UserId): ConnectionIO[Unit] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE users SET last_login_at = $ts WHERE id = $userId""".update.run.map(_ => ())
    }
}
