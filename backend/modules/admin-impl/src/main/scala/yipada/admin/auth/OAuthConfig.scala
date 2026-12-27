package yipada.admin.auth

/** Configuration for Slack OAuth (incoming-webhook scope). */
case class SlackOAuthConfig(
    clientId: String,
    clientSecret: String,
    callbackUrl: String,
    frontendUrl: String,
    authorizeUrl: String = "https://slack.com/oauth/v2/authorize",
    tokenUrl: String = "https://slack.com/api/oauth.v2.access",
)
