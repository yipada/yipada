package yipada.admin.events

import cats.effect.Async
import cats.syntax.all.*
import io.circe.parser.parse
import org.http4s.*
import org.http4s.Method.POST
import org.http4s.client.Client
import org.typelevel.ci.CIStringSyntax
import yipada.admin.db.DeliveryTask

import scala.concurrent.duration.*

class SlackIncomingWebhookSender[F[_]: Async](
    client: Client[F],
    frontendUrl: Option[String] = None,
    allowLocalUrls: Boolean = false,
) {

  def send(task: DeliveryTask): F[DeliveryResult] =
    decodeSlackConfig(task.destinationConfigJson) match {
      case Left(error) =>
        Async[F].pure(DeliveryPermanentFailure(None, s"Invalid Slack config: $error"))
      case Right(webhookUrl) =>
        Uri.fromString(webhookUrl) match {
          case Left(parseError) =>
            Async[F].pure(DeliveryPermanentFailure(None, s"Invalid webhook URL: ${parseError.message}"))
          case Right(uri) =>
            val host = uri.host.map(_.value).getOrElse("")
            Async[F].blocking(WebhookUrlGuard.isBlockedHost(host, allowLocalUrls)).flatMap {
              case true  => Async[F].pure(DeliveryPermanentFailure(None, "Webhook URL host is not allowed"))
              case false => deliver(task, uri)
            }
        }
    }

  private def deliver(task: DeliveryTask, uri: Uri): F[DeliveryResult] = {
    val body = SlackBlockKitFormatter.format(task, frontendUrl).noSpaces

    val request = Request[F](method = POST, uri = uri)
      .withEntity(body)
      .withHeaders(
        Headers(
          Header.Raw(ci"Content-Type", "application/json"),
          Header.Raw(ci"User-Agent", "Yipada/1.0"),
        )
      )

    val call = client
      .run(request)
      .use { response =>
        val statusCode = response.status.code
        if statusCode == 200 then Async[F].pure(DeliverySuccess(statusCode))
        else
          responseErrorMessage(response).map { message =>
            if statusCode >= 500 || statusCode == 429 then DeliveryRetryableFailure(Some(statusCode), message)
            else DeliveryPermanentFailure(Some(statusCode), message)
          }
      }
      .handleError { error =>
        DeliveryRetryableFailure(None, Option(error.getMessage).getOrElse(error.getClass.getSimpleName))
      }

    Async[F].timeoutTo(
      call,
      task.timeoutMs.millis,
      Async[F].pure(
        DeliveryRetryableFailure(None, s"Timeout after ${task.timeoutMs}ms")
      ),
    )
  }

  private def decodeSlackConfig(configJson: String): Either[String, String] =
    parse(configJson).leftMap(_.message).flatMap { json =>
      json.hcursor.get[String]("webhookUrl").leftMap(_.message)
    }

  private def responseErrorMessage(response: Response[F]): F[String] = {
    val statusCode = response.status.code
    response
      .as[String]
      .map { rawBody =>
        val trimmed = rawBody.trim
        if trimmed.isEmpty then s"HTTP $statusCode" else s"HTTP $statusCode: $trimmed"
      }
      .handleError(_ => s"HTTP $statusCode")
  }
}
