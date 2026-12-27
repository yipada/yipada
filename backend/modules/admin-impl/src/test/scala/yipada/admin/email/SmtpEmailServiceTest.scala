package yipada.admin.email

import cats.effect.testing.scalatest.AsyncIOSpec
import cats.effect.{IO, Ref, Resource}
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger

import java.io.{BufferedReader, InputStreamReader, PrintWriter}
import java.net.{InetAddress, ServerSocket}

class SmtpEmailServiceTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  given Logger[IO] = NoOpLogger[IO]

  /** A mail server without STARTTLS that accepts one connection. Gives its port and the commands it received. */
  private val plainServer: Resource[IO, (Int, Ref[IO, List[String]])] =
    for {
      commands <- Resource.eval(Ref.of[IO, List[String]](Nil))
      socket   <- Resource.fromAutoCloseable(IO.blocking(new ServerSocket(0, 1, InetAddress.getLoopbackAddress)))
      _        <- serve(socket, commands).attempt.background
    } yield (socket.getLocalPort, commands)

  private def serve(server: ServerSocket, commands: Ref[IO, List[String]]): IO[Unit] =
    Resource.fromAutoCloseable(IO.blocking(server.accept())).use { client =>
      val in                            = new BufferedReader(new InputStreamReader(client.getInputStream))
      val out                           = new PrintWriter(client.getOutputStream)
      def reply(line: String): IO[Unit] = IO.blocking { out.print(s"$line\r\n"); out.flush() }
      def readBody: IO[Unit] = IO.blocking(in.readLine()).flatMap(l => IO.unlessA(l == null || l == ".")(readBody))
      def loop: IO[Unit]     = IO.blocking(Option(in.readLine())).flatMap {
        case None       => IO.unit
        case Some(line) =>
          commands.update(_ :+ line) >> (line.takeWhile(_ != ' ').toUpperCase match {
            case "DATA" => reply("354 go ahead") >> readBody >> reply("250 ok") >> loop
            case "QUIT" => reply("221 bye")
            case _      => reply("250 ok") >> loop
          })
      }
      reply("220 test") >> loop
    }

  private def service(port: Int, startTls: Boolean) =
    new SmtpEmailService[IO](
      SmtpConfig("127.0.0.1", port, None, None, "yipada@example.com", startTls = startTls, ssl = false)
    )

  private val email = PasswordResetEmailData("user@example.com", "https://yipada.example.com/reset?token=secret")

  "SmtpEmailService" should "not send an email when STARTTLS is on and the server does not support it" in
    plainServer.use { case (port, commands) =>
      for {
        result   <- service(port, startTls = true).sendPasswordReset(email)
        received <- commands.get
      } yield {
        result.isLeft shouldBe true
        received.filter(_.startsWith("MAIL")) shouldBe empty
      }
    }

  it should "send an unencrypted email when STARTTLS is off" in
    plainServer.use { case (port, commands) =>
      for {
        result   <- service(port, startTls = false).sendPasswordReset(email)
        received <- commands.get
      } yield {
        result shouldBe Right(())
        received.filter(_.startsWith("MAIL")) should not be empty
      }
    }
}
