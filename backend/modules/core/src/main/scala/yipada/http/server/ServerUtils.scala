package yipada.http.server

import cats.effect.{IO, Resource}
import com.comcast.ip4s.{Host, Port}
import fs2.io.net.SocketOption
import org.http4s.dsl.io.*
import org.http4s.ember.server.EmberServerBuilder
import org.http4s.server.Server
import org.http4s.server.middleware.Logger as Http4sLogger
import org.http4s.{HttpApp, HttpRoutes}
import org.typelevel.log4cats.Logger
import yipada.http.SensitiveHeaders

import scala.concurrent.duration.*

object ServerUtils {

  /** Http4sLogger middleware with standard config. */
  def logging(service: HttpRoutes[IO], logger: Logger[IO]): HttpApp[IO] = Http4sLogger
    .httpRoutes[IO](
      logHeaders = true,
      logBody = false,
      redactHeadersWhen = SensitiveHeaders.isSensitive,
      logAction = Some((msg: String) => logger.debug(msg)),
    )(service)
    .orNotFound

  /** Standard health routes: /live and /ready (DB readiness check). */
  def healthRoutes(readinessCheck: IO[Boolean]): HttpRoutes[IO] =
    HttpRoutes.of[IO] {
      case GET -> Root / "live" =>
        Ok("live")
      case GET -> Root / "ready" =>
        readinessCheck.flatMap {
          case true  => Ok("ready")
          case false => ServiceUnavailable("database unavailable")
        }
    }

  /** Standard EmberServerBuilder config (keepAlive, noDelay, 5s shutdown). */
  def buildEmberServer(host: Host, port: Port, httpApp: HttpApp[IO]): Resource[IO, Server] =
    EmberServerBuilder
      .default[IO]
      .withHost(host)
      .withPort(port)
      .withHttpApp(httpApp)
      .withAdditionalSocketOptions(
        List(
          SocketOption.keepAlive(true),
          SocketOption.noDelay(true),
        )
      )
      .withShutdownTimeout(5.seconds)
      .build
}
