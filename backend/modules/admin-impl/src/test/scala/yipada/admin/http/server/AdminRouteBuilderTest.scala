package yipada.admin.http.server

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class AdminRouteBuilderTest extends AnyFlatSpec with Matchers {

  "isPasswordOnlyPath" should "switch off password and token based invitation endpoints" in
    List(
      "/api/v1/setup",
      "/api/v1/auth/login",
      "/api/v1/auth/me/password",
      "/api/v1/password-reset/request",
      "/api/v1/invitations/{token}/accept",
      "/api/v1/invitations/{token}/join",
    ).foreach(path => withClue(path)(AdminRouteBuilder.isPasswordOnlyPath(path) shouldBe true))

  it should "keep the endpoints SSO needs" in
    List(
      "/api/v1/setup/status",
      "/api/v1/auth/me",
      "/api/v1/auth/refresh",
      "/api/v1/auth/oidc/login",
      "/api/v1/auth/oidc/callback",
      "/api/v1/invitations/{token}",
      "/api/v1/orgs/{orgId}/invitations",
    ).foreach(path => withClue(path)(AdminRouteBuilder.isPasswordOnlyPath(path) shouldBe false))
}
