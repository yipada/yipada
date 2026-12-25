package yipada.http

import cats.data.Kleisli
import cats.effect.Sync
import cats.syntax.all.*
import io.sentry.protocol.Request
import io.sentry.{Sentry, SentryLevel}
import org.http4s.{HttpApp, Response}

import scala.jdk.CollectionConverters.*

object SentryMiddleware {
  def apply[F[_]: Sync](http: HttpApp[F]): HttpApp[F] =
    Kleisli { req =>
      http(req).handleErrorWith { error =>
        Sync[F].delay {
          val sentryRequest = new Request()
          sentryRequest.setUrl(req.uri.path.renderString)
          sentryRequest.setMethod(req.method.name)
          sentryRequest.setHeaders(
            SensitiveHeaders.sanitize(req.headers).asJava
          )

          Sentry.withScope { scope =>
            scope.setRequest(sentryRequest)
            scope.setLevel(SentryLevel.ERROR)
            val _ = Sentry.captureException(error)
          }
        } *> Sync[F].raiseError[Response[F]](error)
      }
    }
}
