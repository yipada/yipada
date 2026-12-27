package yipada.admin.email

import cats.effect.Async
import cats.syntax.all.*
import ciris.Secret
import jakarta.mail.internet.{InternetAddress, MimeMessage}
import jakarta.mail.{Authenticator, Message, PasswordAuthentication, Session, Transport}
import org.typelevel.log4cats.Logger

import java.util.Properties

/**
 * SMTP settings. All values come from environment variables, see `SharedConfig.smtpConfig`.
 *
 * @param startTls upgrade the connection with STARTTLS, and send nothing if the server does not support it (typical for
 *                 port 587)
 * @param ssl      use implicit TLS from the start (typical for port 465)
 */
case class SmtpConfig(
    host: String,
    port: Int,
    username: Option[String],
    password: Option[Secret[String]],
    from: String,
    startTls: Boolean,
    ssl: Boolean,
)

/** Sends transactional emails (password reset, invitation, email confirmation) over SMTP. */
class SmtpEmailService[F[_]: Async: Logger](config: SmtpConfig) extends EmailService[F] {

  val isEnabled: Boolean = true

  private val logger = Logger[F]

  private val session: Session = {
    val props = new Properties()
    props.put("mail.transport.protocol", "smtp")
    props.put("mail.smtp.host", config.host)
    props.put("mail.smtp.port", config.port.toString)
    props.put("mail.smtp.starttls.enable", config.startTls.toString)
    props.put("mail.smtp.starttls.required", config.startTls.toString)
    props.put("mail.smtp.ssl.enable", config.ssl.toString)
    props.put("mail.smtp.connectiontimeout", "10000")
    props.put("mail.smtp.timeout", "10000")
    props.put("mail.smtp.writetimeout", "10000")
    config.username match {
      case Some(user) =>
        props.put("mail.smtp.auth", "true")
        val pass = config.password.map(_.value).getOrElse("")
        Session.getInstance(
          props,
          new Authenticator {
            override protected def getPasswordAuthentication: PasswordAuthentication =
              new PasswordAuthentication(user, pass)
          },
        )
      case None => Session.getInstance(props)
    }
  }

  def sendPasswordReset(data: PasswordResetEmailData): F[Either[EmailError, Unit]] =
    send(
      to = data.recipientEmail,
      subject = "Reset your password",
      body = s"""We received a request to reset your password.
           |
           |Reset it here: ${data.resetUrl}
           |
           |If you did not request this, you can ignore this email.""".stripMargin,
    )

  def sendInvitation(data: InvitationEmailData): F[Either[EmailError, Unit]] =
    send(
      to = data.recipientEmail,
      subject = s"${data.inviterFirstName} ${data.inviterLastName} invited you to ${data.organizationName}",
      body = s"""${data.inviterFirstName} ${data.inviterLastName} invited you to join ${data.organizationName}.
           |
           |Accept the invitation: ${data.inviteUrl}""".stripMargin,
    )

  def sendEmailConfirmation(data: EmailConfirmationData): F[Either[EmailError, Unit]] =
    send(
      to = data.recipientEmail,
      subject = "Confirm your email address",
      body = s"""Hi ${data.firstName},
           |
           |Confirm your email address here: ${data.confirmUrl}""".stripMargin,
    )

  private def send(to: String, subject: String, body: String): F[Either[EmailError, Unit]] =
    Async[F].blocking {
      val message = new MimeMessage(session)
      message.setFrom(new InternetAddress(config.from))
      message.setRecipients(Message.RecipientType.TO, to)
      message.setSubject(subject, "UTF-8")
      message.setText(body, "UTF-8")
      Transport.send(message)
    }.attempt.flatMap {
      case Right(_)                                        => Right(()).pure[F]
      case Left(e: jakarta.mail.internet.AddressException) =>
        logger
          .warn(s"[SMTP] Invalid recipient $to: ${e.getMessage}")
          .as(Left(EmailError.InvalidRecipient(e.getMessage)))
      case Left(e) =>
        logger.warn(e)(s"[SMTP] Failed to send '$subject' to $to").as(Left(EmailError.SendFailed(e.getMessage)))
    }
}
