package yipada.admin.auth

/**
 * Password validation policy.
 *
 * Requirements:
 *   - Minimum 8 characters
 *   - Maximum 72 characters (BCrypt limitation)
 *   - At least one uppercase letter
 *   - At least one lowercase letter
 *   - At least one digit
 */
object PasswordPolicy {

  val MinLength = 8
  val MaxLength = 72 // BCrypt truncates beyond this

  /** Validates a password against the policy. Returns Right(()) if valid, Left(error message) if invalid. */
  def validate(password: String): Either[String, Unit] =
    if password.length < MinLength then Left(s"Password must be at least $MinLength characters")
    else if password.length > MaxLength then Left(s"Password must be at most $MaxLength characters")
    else if !password.exists(_.isUpper) then Left("Password must contain at least one uppercase letter")
    else if !password.exists(_.isLower) then Left("Password must contain at least one lowercase letter")
    else if !password.exists(_.isDigit) then Left("Password must contain at least one digit")
    else Right(())

  /** Returns a human-readable description of the password requirements. */
  val requirements: String =
    s"Password must be $MinLength-$MaxLength characters with at least one uppercase letter, one lowercase letter, and one digit"
}
