package yipada.core.db

import java.sql.SQLException

sealed trait RepositoryError {

  /** Get a user-friendly message for this error */
  def userMessage: String = this match {
    case RepositoryError.UniqueConstraintViolation(_, _) => "A record with this identifier already exists"
    case RepositoryError.ForeignKeyViolation(_, _)       => "Referenced record does not exist"
    case RepositoryError.NotFound(entity, id)            => s"$entity with ID $id not found"
    case RepositoryError.DatabaseError(msg, _)           => s"Database error: $msg"
  }
}

object RepositoryError {
  case class UniqueConstraintViolation(constraint: String, detail: Option[String] = None) extends RepositoryError
  case class ForeignKeyViolation(constraint: String, detail: Option[String] = None)       extends RepositoryError
  case class NotFound(entity: String, id: String)                                         extends RepositoryError
  case class DatabaseError(message: String, cause: Option[Throwable] = None)              extends RepositoryError

  def fromSqlException(e: SQLException): RepositoryError = {
    val state   = Option(e.getSQLState).getOrElse("")
    val message = Option(e.getMessage).getOrElse("Unknown database error")

    state match {
      case s if s.startsWith("23505") => UniqueConstraintViolation(message, Some(s))
      case s if s.startsWith("23503") => ForeignKeyViolation(message, Some(s))
      case _                          => DatabaseError(message, Some(e))
    }
  }
}
