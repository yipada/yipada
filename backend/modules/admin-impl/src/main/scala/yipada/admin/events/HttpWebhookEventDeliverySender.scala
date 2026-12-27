package yipada.admin.events

import cats.effect.{Async, Clock}
import cats.syntax.all.*
import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import org.http4s.*
import org.http4s.Method.POST
import org.http4s.client.Client
import org.typelevel.ci.{CIString, CIStringSyntax}
import yipada.admin.db.{DeliveryTask, DestinationType}

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import scala.concurrent.duration.*

class HttpWebhookEventDeliverySender[F[_]: Async](
    client: Client[F],
    slackSender: SlackIncomingWebhookSender[F],
    allowLocalUrls: Boolean = false,
) extends EventDeliverySender[F] {

  override def send(task: DeliveryTask): F[DeliveryResult] =
    task.destinationType match {
      case DestinationType.WebhookHttp          => sendWebhook(task)
      case DestinationType.SlackIncomingWebhook => slackSender.send(task)
    }

  private def sendWebhook(task: DeliveryTask): F[DeliveryResult] =
    decodeWebhookConfig(task.destinationConfigJson) match {
      case Left(error) =>
        Async[F].pure(DeliveryPermanentFailure(None, s"Invalid webhook config: $error"))
      case Right(config) =>
        Uri.fromString(config.url) match {
          case Left(parseError) =>
            Async[F].pure(DeliveryPermanentFailure(None, s"Invalid webhook URL: ${parseError.message}"))
          case Right(uri) =>
            val host = uri.host.map(_.value).getOrElse("")
            Async[F].blocking(WebhookUrlGuard.isBlockedHost(host, allowLocalUrls)).flatMap {
              case true  => Async[F].pure(DeliveryPermanentFailure(None, "Webhook URL host is not allowed"))
              case false => deliver(task, config, uri)
            }
        }
    }

  private def deliver(task: DeliveryTask, config: WebhookConfig, uri: Uri): F[DeliveryResult] =
    Clock[F].realTimeInstant.flatMap { now =>
      val timestamp   = now.getEpochSecond.toString
      val payloadJson = parse(task.eventPayloadJson).getOrElse(Json.fromString(task.eventPayloadJson))
      val body        = Json
        .obj(
          "eventId"              -> task.eventId.asJson,
          "eventType"            -> task.eventType.asJson,
          "occurredAt"           -> task.occurredAt.toString.asJson,
          "eventVersion"         -> task.eventVersion.asJson,
          "payloadSchemaVersion" -> task.payloadSchemaVersion.asJson,
          "payload"              -> payloadJson,
        )
        .noSpaces
      val payloadToSign = s"$timestamp:$body"
      val signatures    = signingSecrets(task, now).map { secret =>
        s"sha256=${hmacSha256Hex(secret, payloadToSign)}"
      }
      val signature = signatures.mkString(",")

      val baseHeaders = Headers(
        Header.Raw(ci"Content-Type", "application/json"),
        Header.Raw(ci"User-Agent", "Yipada/1.0"),
        Header.Raw(ci"Cache-Control", "no-cache"),
        Header.Raw(ci"X-Yipada-Event-Id", task.eventId),
        Header.Raw(ci"X-Yipada-Delivery-Id", task.deliveryId),
        Header.Raw(ci"X-Yipada-Event-Type", task.eventType),
        Header.Raw(ci"X-Yipada-Signature", signature),
        Header.Raw(ci"X-Yipada-Timestamp", timestamp),
      )

      val configHeaders = Headers(config.headers.toList.map { case (name, value) =>
        Header.Raw(CIString(name), value)
      })

      val request = Request[F](method = POST, uri = uri)
        .withEntity(body)
        .withHeaders(baseHeaders ++ configHeaders)

      val call = client
        .run(request)
        .use { response =>
          val statusCode = response.status.code
          if statusCode >= 200 && statusCode < 300 then Async[F].pure(DeliverySuccess(statusCode))
          else
            responseErrorMessage(response).map { message =>
              if isRetryableStatus(statusCode) then DeliveryRetryableFailure(Some(statusCode), message)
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

  private def decodeWebhookConfig(configJson: String): Either[String, WebhookConfig] =
    parse(configJson).leftMap(_.message).flatMap { json =>
      val c = json.hcursor
      for {
        url <- c.get[String]("url").leftMap(_.message)
      } yield WebhookConfig(
        url = url,
        headers = c.get[Map[String, String]]("headers").toOption.getOrElse(Map.empty),
      )
    }

  private def hmacSha256Hex(secret: String, data: String): String = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
    val bytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8))
    HexFormat.of().formatHex(bytes)
  }

  private def isRetryableStatus(statusCode: Int): Boolean =
    statusCode match {
      case 408 | 409 | 425 | 429 => true
      case code if code >= 500   => true
      case _                     => false
    }

  private def responseErrorMessage(response: Response[F]): F[String] = {
    val statusCode = response.status.code
    response
      .as[String]
      .map { rawBody =>
        val trimmed = rawBody.trim
        if trimmed.isEmpty then s"HTTP $statusCode" else trimmed
      }
      .handleError(_ => s"HTTP $statusCode")
  }

  private def signingSecrets(task: DeliveryTask, now: Instant): List[String] =
    if isWithinRotationGracePeriod(task, now) then (task.secretCurrent :: task.secretPrevious.toList).distinct
    else List(task.secretCurrent)

  private def isWithinRotationGracePeriod(task: DeliveryTask, now: Instant): Boolean =
    task.oldSecretValidUntil.exists { oldSecretValidUntil =>
      now.isBefore(oldSecretValidUntil)
    }
}

private case class WebhookConfig(
    url: String,
    headers: Map[String, String],
)
