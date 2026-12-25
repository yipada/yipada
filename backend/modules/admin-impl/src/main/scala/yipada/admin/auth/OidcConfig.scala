package yipada.admin.auth

/**
 * Configuration for OIDC login (authorization code flow with PKCE, run by the backend).
 *
 * @param issuerUrl
 *   The OIDC issuer URL (e.g. "https://idp.example.com/realms/myrealm"). Endpoints are found through
 *   `/.well-known/openid-configuration`.
 * @param clientId
 *   Client id registered at the IdP. ID tokens must have it as audience.
 * @param clientSecret
 *   Client secret registered at the IdP.
 * @param redirectUrl
 *   Public URL of this server's `/api/v1/auth/oidc/callback`, as registered at the IdP.
 * @param frontendUrl
 *   Public dashboard URL users are sent back to after login.
 * @param scopes
 *   Space separated scopes to request.
 * @param adminEmails
 *   Lower-case emails that become system admins on login (needs a verified email). This is how the first administrator
 *   gets in.
 * @param defaultOrg
 *   Name of an existing organization new users are added to on their first login.
 * @param defaultGroup
 *   Name of a group in [[defaultOrg]] new users are added to on their first login.
 */
case class OidcConfig(
    issuerUrl: String,
    clientId: String,
    clientSecret: String,
    redirectUrl: String,
    frontendUrl: String,
    scopes: String = "openid email profile",
    adminEmails: Set[String] = Set.empty,
    defaultOrg: Option[String] = None,
    defaultGroup: Option[String] = None
) {
  def audience: Option[String] = Some(clientId)
}
