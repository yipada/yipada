package yipada.admin.auth

import cats.effect.Sync
import cats.syntax.all.*
import tsec.passwordhashers.*
import tsec.passwordhashers.jca.BCrypt

/** Service for password hashing and verification using BCrypt. */
trait PasswordAuth[F[_]] {

  /** Hash a plain text password for storage. */
  def hashPassword(plainText: String): F[String]

  /** Verify a plain text password against a stored hash. */
  def checkPassword(plainText: String, hash: String): F[Boolean]
}

object PasswordAuth {
  def apply[F[_]: Sync]: PasswordAuth[F] = new PasswordAuth[F] {
    override def hashPassword(plainText: String): F[String] =
      BCrypt.hashpw[F](plainText).map(_.toString)

    override def checkPassword(plainText: String, hash: String): F[Boolean] =
      BCrypt.checkpwBool[F](plainText, PasswordHash[BCrypt](hash))
  }
}
