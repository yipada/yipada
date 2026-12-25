package yipada.admin.events

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class WebhookUrlGuardTest extends AnyFlatSpec with Matchers {

  private def blocked(host: String) = WebhookUrlGuard.isBlockedHost(host, allowLocalUrls = false)

  "WebhookUrlGuard" should "block loopback, private, link-local and any-local addresses" in
    List("localhost", "127.0.0.1", "10.0.0.5", "192.168.1.1", "172.16.0.1", "169.254.169.254", "0.0.0.0").foreach {
      host => withClue(host)(blocked(host) shouldBe true)
    }

  it should "block IPv6 loopback, unique-local and link-local literals" in
    List("::1", "[::1]", "fd00::1", "fc00::1", "fe80::1", "::").foreach { host =>
      withClue(host)(blocked(host) shouldBe true)
    }

  it should "block internal hostnames" in
    List("metadata.google.internal", "db.internal", "printer.local").foreach { host =>
      withClue(host)(blocked(host) shouldBe true)
    }

  it should "allow public IP literals" in {
    blocked("93.184.216.34") shouldBe false
    blocked("2606:2800:220:1:248:1893:25c8:1946") shouldBe false
  }

  it should "allow everything when local URLs are enabled" in {
    WebhookUrlGuard.isBlockedHost("127.0.0.1", allowLocalUrls = true) shouldBe false
  }
}
