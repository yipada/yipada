package yipada.admin.auth

import cats.effect.Async
import cats.syntax.all.*
import io.circe.{Decoder, HCursor}
import org.http4s.circe.*
import org.http4s.client.Client
import org.http4s.headers.Accept
import org.http4s.{EntityDecoder, MediaType, Method, Request, Uri}
import org.typelevel.log4cats.Logger

case class SlackIncomingWebhookInfo(
    url: String,
    channel: String,
    channelId: String,
    configurationUrl: String,
)

object SlackIncomingWebhookInfo {
  given Decoder[SlackIncomingWebhookInfo] = (c: HCursor) =>
    for {
      url              <- c.downField("url").as[String]
      channel          <- c.downField("channel").as[String]
      channelId        <- c.downField("channel_id").as[String]
      configurationUrl <- c.downField("configuration_url").as[String]
    } yield SlackIncomingWebhookInfo(url, channel, channelId, configurationUrl)
}

case class SlackOAuthResponse(
    ok: Boolean,
    teamId: String,
    teamName: String,
    incomingWebhook: SlackIncomingWebhookInfo,
)

object SlackOAuthResponse {
  given Decoder[SlackOAuthResponse] = (c: HCursor) =>
    for {
      ok              <- c.downField("ok").as[Boolean]
      teamId          <- c.downField("team").downField("id").as[String]
      teamName        <- c.downField("team").downField("name").as[String]
      incomingWebhook <- c.downField("incoming_webhook").as[SlackIncomingWebhookInfo]
    } yield SlackOAuthResponse(ok, teamId, teamName, incomingWebhook)
}

enum SlackOAuthError {
  case TokenExchangeFailed(message: String)
  case InvalidResponse(message: String)
}

class SlackOAuthService[F[_]: Async: Logger](
    client: Client[F],
    config: SlackOAuthConfig,
) {

  private val logger = Logger[F]

  def generateAuthUrl(state: String): String = {
    val params = Map(
      "client_id"    -> config.clientId,
      "scope"        -> "incoming-webhook",
      "redirect_uri" -> config.callbackUrl,
      "state"        -> state,
    )
    val query = params.map { case (k, v) => s"$k=${Uri.encode(v)}" }.mkString("&")
    s"${config.authorizeUrl}?$query"
  }

  def exchangeCode(code: String): F[Either[SlackOAuthError, SlackOAuthResponse]] = {
    val uri    = Uri.unsafeFromString(config.tokenUrl)
    val params = Map(
      "client_id"     -> config.clientId,
      "client_secret" -> config.clientSecret,
      "code"          -> code,
      "redirect_uri"  -> config.callbackUrl,
    )

    val request = Request[F](Method.POST, uri)
      .withHeaders(Accept(MediaType.application.json))
      .withEntity(org.http4s.UrlForm(params.toSeq*))

    given EntityDecoder[F, SlackOAuthResponse] = jsonOf[F, SlackOAuthResponse]

    client
      .expect[SlackOAuthResponse](request)
      .flatMap { resp =>
        if resp.ok then Async[F].pure(Right(resp))
        else Async[F].pure(Left(SlackOAuthError.InvalidResponse("Slack API returned ok=false")))
      }
      .handleErrorWith { e =>
        logger.error(e)("Slack OAuth token exchange failed") >>
          Async[F].pure(Left(SlackOAuthError.TokenExchangeFailed(e.getMessage)))
      }
  }
}

object SlackOAuthService {
  def apply[F[_]: Async: Logger](
      client: Client[F],
      config: SlackOAuthConfig,
  ): SlackOAuthService[F] =
    new SlackOAuthService[F](client, config)
}
