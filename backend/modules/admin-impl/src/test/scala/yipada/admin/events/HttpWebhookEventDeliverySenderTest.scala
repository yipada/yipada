package yipada.admin.events

import cats.effect.testing.scalatest.AsyncIOSpec
import cats.effect.{IO, Ref}
import io.circe.parser.parse
import org.http4s.client.Client
import org.http4s.{HttpApp, Request, Response, Status}
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.admin.db.{DeliveryTask, DestinationType}
import yipada.test.TestSupport

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import scala.concurrent.duration.*

class HttpWebhookEventDeliverySenderTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with TestSupport {

  private def baseTask(
      destinationType: DestinationType = DestinationType.WebhookHttp,
      destinationConfigJson: String = """{"url":"https://example.test/webhook"}""",
      timeoutMs: Int = 5000,
      secretCurrent: String = "test-secret",
      secretPrevious: Option[String] = None,
      oldSecretValidUntil: Option[Instant] = None,
  ): DeliveryTask =
    DeliveryTask(
      id = 1L,
      deliveryId = "delivery-123",
      eventOutboxId = 10L,
      eventId = "event-123",
      orgId = orgId(1),
      eventType = EventTypes.FlagUpdated.dbKey,
      occurredAt = Instant.parse("2026-02-20T00:00:00Z"),
      eventPayloadJson = """{"key":"test-flag","enabled":true}""",
      eventVersion = 1,
      payloadSchemaVersion = 1,
      destinationId = 99,
      destinationType = destinationType,
      destinationConfigJson = destinationConfigJson,
      secretCurrent = secretCurrent,
      secretPrevious = secretPrevious,
      oldSecretValidUntil = oldSecretValidUntil,
      timeoutMs = timeoutMs,
      maxAttempts = 10,
      attemptCount = 1,
    )

  private def hmacSha256Hex(secret: String, data: String): String = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
    HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)))
  }

  "send" should "return success for 2xx webhook responses and include signed headers" in {
    for {
      captured <- Ref.of[IO, Option[(Request[IO], String)]](None)
      client = Client.fromHttpApp(HttpApp[IO] { req =>
        req.as[String].flatMap { body =>
          captured.set(Some((req, body))) *> IO.pure(Response[IO](Status.Ok))
        }
      })
      sender = new HttpWebhookEventDeliverySender[IO](client, new SlackIncomingWebhookSender[IO](client))
      result         <- sender.send(baseTask())
      requestAndBody <- captured.get
    } yield {
      result shouldBe DeliverySuccess(Status.Ok.code)

      val (request, body) = requestAndBody.getOrElse(fail("expected webhook request to be captured"))
      val headers         = request.headers.headers.map(h => h.name.toString -> h.value).toMap
      val signature       = headers.getOrElse("X-Yipada-Signature", fail("missing signature header"))
      val timestamp       = headers.getOrElse("X-Yipada-Timestamp", fail("missing timestamp header"))

      headers.get("X-Yipada-Event-Id") shouldBe Some("event-123")
      headers.get("X-Yipada-Delivery-Id") shouldBe Some("delivery-123")
      headers.get("X-Yipada-Event-Type") shouldBe Some(EventTypes.FlagUpdated.dbKey)
      headers.get("User-Agent") shouldBe Some("Yipada/1.0")
      headers.get("Cache-Control") shouldBe Some("no-cache")
      signature shouldBe s"sha256=${hmacSha256Hex("test-secret", s"$timestamp:$body")}"

      val parsed = parse(body).fold(error => fail(error.message), identity)
      val c      = parsed.hcursor
      c.get[String]("eventId").toOption shouldBe Some("event-123")
      c.get[String]("eventType").toOption shouldBe Some(EventTypes.FlagUpdated.dbKey)
      c.get[String]("occurredAt").toOption shouldBe Some("2026-02-20T00:00:00Z")
      c.get[Int]("eventVersion").toOption shouldBe Some(1)
      c.get[Int]("payloadSchemaVersion").toOption shouldBe Some(1)
    }
  }

  it should "pass through scope from event payload in webhook body" in {
    val payloadWithScope =
      """{"flag":{"id":10},"scope":{"actor":{"id":42,"email":"user@example.com","name":"Jane Doe"},"org":{"id":1,"name":"Acme"}}}"""
    for {
      captured <- Ref.of[IO, Option[String]](None)
      client = Client.fromHttpApp(HttpApp[IO] { req =>
        req.as[String].flatMap { body =>
          captured.set(Some(body)) *> IO.pure(Response[IO](Status.Ok))
        }
      })
      sender = new HttpWebhookEventDeliverySender[IO](client, new SlackIncomingWebhookSender[IO](client))
      _    <- sender.send(baseTask().copy(eventPayloadJson = payloadWithScope))
      body <- captured.get.map(_.getOrElse(fail("expected body")))
    } yield {
      val parsed = parse(body).fold(e => fail(e.message), identity)
      val scope  = parsed.hcursor.downField("payload").downField("scope")
      scope.downField("actor").get[Int]("id").toOption shouldBe Some(42)
      scope.downField("actor").get[String]("email").toOption shouldBe Some("user@example.com")
      scope.downField("org").get[String]("name").toOption shouldBe Some("Acme")
    }
  }

  it should "classify retryable and permanent HTTP statuses" in {
    val retryClient = Client.fromHttpApp(HttpApp[IO](_ => IO.pure(Response[IO](Status.InternalServerError))))
    val failClient  = Client.fromHttpApp(HttpApp[IO](_ => IO.pure(Response[IO](Status.BadRequest))))
    val senderRetry =
      new HttpWebhookEventDeliverySender[IO](retryClient, new SlackIncomingWebhookSender[IO](retryClient))
    val senderFail = new HttpWebhookEventDeliverySender[IO](failClient, new SlackIncomingWebhookSender[IO](failClient))

    (for {
      retryResult <- senderRetry.send(baseTask())
      failResult  <- senderFail.send(baseTask())
    } yield {
      retryResult shouldBe DeliveryRetryableFailure(Some(500), "HTTP 500")
      failResult shouldBe DeliveryPermanentFailure(Some(400), "HTTP 400")
    })
  }

  it should "propagate non-2xx response body messages when present" in {
    val retryClient =
      Client.fromHttpApp(
        HttpApp[IO](_ => IO.pure(Response[IO](Status.InternalServerError).withEntity("upstream exploded")))
      )
    val failClient =
      Client.fromHttpApp(HttpApp[IO](_ => IO.pure(Response[IO](Status.BadRequest).withEntity("bad signature"))))
    val senderRetry =
      new HttpWebhookEventDeliverySender[IO](retryClient, new SlackIncomingWebhookSender[IO](retryClient))
    val senderFail = new HttpWebhookEventDeliverySender[IO](failClient, new SlackIncomingWebhookSender[IO](failClient))

    (for {
      retryResult <- senderRetry.send(baseTask())
      failResult  <- senderFail.send(baseTask())
    } yield {
      retryResult shouldBe DeliveryRetryableFailure(Some(500), "upstream exploded")
      failResult shouldBe DeliveryPermanentFailure(Some(400), "bad signature")
    })
  }

  it should "sign with both secrets during 24-hour rotation grace period" in {
    for {
      captured <- Ref.of[IO, Option[(Request[IO], String)]](None)
      client = Client.fromHttpApp(HttpApp[IO] { req =>
        req.as[String].flatMap { body =>
          captured.set(Some((req, body))) *> IO.pure(Response[IO](Status.Ok))
        }
      })
      sender = new HttpWebhookEventDeliverySender[IO](client, new SlackIncomingWebhookSender[IO](client))
      _ <- sender.send(
        baseTask(
          secretCurrent = "new-secret",
          secretPrevious = Some("old-secret"),
          oldSecretValidUntil = Some(Instant.now().plusSeconds(24 * 60 * 60)),
        )
      )
      requestAndBody <- captured.get
    } yield {
      val (request, body) = requestAndBody.getOrElse(fail("expected webhook request to be captured"))
      val headers         = request.headers.headers.map(h => h.name.toString -> h.value).toMap
      val signature       = headers.getOrElse("X-Yipada-Signature", fail("missing signature header"))
      val timestamp       = headers.getOrElse("X-Yipada-Timestamp", fail("missing timestamp header"))
      val currentSig      = hmacSha256Hex("new-secret", s"$timestamp:$body")
      val previousSig     = hmacSha256Hex("old-secret", s"$timestamp:$body")
      signature shouldBe s"sha256=$currentSig,sha256=$previousSig"
    }
  }

  it should "sign with current secret after 24-hour rotation grace period" in {
    for {
      captured <- Ref.of[IO, Option[(Request[IO], String)]](None)
      client = Client.fromHttpApp(HttpApp[IO] { req =>
        req.as[String].flatMap { body =>
          captured.set(Some((req, body))) *> IO.pure(Response[IO](Status.Ok))
        }
      })
      sender = new HttpWebhookEventDeliverySender[IO](client, new SlackIncomingWebhookSender[IO](client))
      _ <- sender.send(
        baseTask(
          secretCurrent = "new-secret",
          secretPrevious = Some("old-secret"),
          oldSecretValidUntil = Some(Instant.now().minusSeconds(60)),
        )
      )
      requestAndBody <- captured.get
    } yield {
      val (request, body) = requestAndBody.getOrElse(fail("expected webhook request to be captured"))
      val headers         = request.headers.headers.map(h => h.name.toString -> h.value).toMap
      val signature       = headers.getOrElse("X-Yipada-Signature", fail("missing signature header"))
      val timestamp       = headers.getOrElse("X-Yipada-Timestamp", fail("missing timestamp header"))
      signature shouldBe s"sha256=${hmacSha256Hex("new-secret", s"$timestamp:$body")}"
    }
  }

  it should "return retryable failure on timeout" in {
    val slowClient = Client.fromHttpApp(HttpApp[IO](_ => IO.sleep(200.millis) *> IO.pure(Response[IO](Status.Ok))))
    val sender     = new HttpWebhookEventDeliverySender[IO](slowClient, new SlackIncomingWebhookSender[IO](slowClient))

    sender.send(baseTask(timeoutMs = 10)).asserting { result =>
      result shouldBe DeliveryRetryableFailure(None, "Timeout after 10ms")
    }
  }

  it should "return permanent failure for invalid config" in {
    val client = Client.fromHttpApp(HttpApp[IO](_ => IO.pure(Response[IO](Status.Ok))))
    val sender = new HttpWebhookEventDeliverySender[IO](client, new SlackIncomingWebhookSender[IO](client))

    sender.send(baseTask(destinationConfigJson = """{"headers":{"X-Test":"1"}}""")).asserting { result =>
      result shouldBe a[DeliveryPermanentFailure]
      result.message should startWith("Invalid webhook config:")
    }
  }

  it should "refuse to deliver to an internal host, for webhooks and Slack alike" in {
    for {
      calls <- Ref.of[IO, Int](0)
      client = Client.fromHttpApp(HttpApp[IO](_ => calls.update(_ + 1) *> IO.pure(Response[IO](Status.Ok))))
      sender = new HttpWebhookEventDeliverySender[IO](client, new SlackIncomingWebhookSender[IO](client))
      webhook <- sender.send(baseTask(destinationConfigJson = """{"url":"http://127.0.0.1:8080/hook"}"""))
      slack   <- sender.send(
        baseTask(
          destinationType = DestinationType.SlackIncomingWebhook,
          destinationConfigJson = """{"webhookUrl":"http://169.254.169.254/latest"}""",
        )
      )
      count <- calls.get
    } yield {
      webhook shouldBe a[DeliveryPermanentFailure]
      slack shouldBe a[DeliveryPermanentFailure]
      slack.message shouldBe "Webhook URL host is not allowed"
      count shouldBe 0
    }
  }
}
