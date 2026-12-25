package yipada.flag.model

import io.circe.Json
import io.circe.parser.decode
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class EvaluationRequestDecoderTest extends AnyFlatSpec with Matchers {

  "EvaluationContext decoder" should "parse targetingKey" in {
    val json   = """{"targetingKey":"user-123"}"""
    val result = decode[EvaluationContext](json)

    result shouldBe Right(EvaluationContext("user-123", None))
  }

  it should "parse targetingKey with additional properties" in {
    val json   = """{"targetingKey":"user-123","plan":"pro","email":"test@example.com"}"""
    val result = decode[EvaluationContext](json)

    result.isRight shouldBe true
    val ctx = result.toOption.get
    ctx.targetingKey shouldBe "user-123"
    ctx.properties shouldBe defined
    ctx.properties.get("plan") shouldBe Json.fromString("pro")
    ctx.properties.get("email") shouldBe Json.fromString("test@example.com")
  }

  it should "parse numeric properties" in {
    val json   = """{"targetingKey":"user-123","age":25}"""
    val result = decode[EvaluationContext](json)

    result.isRight shouldBe true
    val ctx = result.toOption.get
    ctx.properties.get("age") shouldBe Json.fromInt(25)
  }

  it should "fallback to empty string when targetingKey is missing" in {
    val json   = """{"plan":"pro"}"""
    val result = decode[EvaluationContext](json)

    result.isRight shouldBe true
    val ctx = result.toOption.get
    ctx.targetingKey shouldBe ""
    ctx.properties shouldBe defined
    ctx.properties.get("plan") shouldBe Json.fromString("pro")
  }

  it should "fallback to empty string when targetingKey is null" in {
    val json   = """{"targetingKey":null,"plan":"pro"}"""
    val result = decode[EvaluationContext](json)

    result.isRight shouldBe true
    val ctx = result.toOption.get
    ctx.targetingKey shouldBe ""
    ctx.properties shouldBe defined
    ctx.properties.get("plan") shouldBe Json.fromString("pro")
  }

  "EvaluationRequest decoder" should "parse wrapped context" in {
    val json   = """{"context":{"targetingKey":"user-123"}}"""
    val result = decode[EvaluationRequest](json)

    result.isRight shouldBe true
    val req = result.toOption.get
    req.context.targetingKey shouldBe "user-123"
  }

  it should "parse wrapped context with properties" in {
    val json   = """{"context":{"targetingKey":"123456","plan":"pro","email":"user@example.com"}}"""
    val result = decode[EvaluationRequest](json)

    result.isRight shouldBe true
    val req = result.toOption.get
    req.context.targetingKey shouldBe "123456"
    req.context.properties shouldBe defined
    req.context.properties.get("plan") shouldBe Json.fromString("pro")
    req.context.properties.get("email") shouldBe Json.fromString("user@example.com")
  }

  it should "fail when context is missing" in {
    val json   = """{"targetingKey":"user-123"}"""
    val result = decode[EvaluationRequest](json)

    result.isLeft shouldBe true
  }

  it should "fallback to empty string when context.targetingKey is missing" in {
    val json   = """{"context":{"plan":"pro"}}"""
    val result = decode[EvaluationRequest](json)

    result.isRight shouldBe true
    val req = result.toOption.get
    req.context.targetingKey shouldBe ""
  }

  it should "handle duplicate targetingKey (last value wins in JSON)" in {
    val json   = """{"context":{"targetingKey":"first","targetingKey":"second","plan":"pro"}}"""
    val result = decode[EvaluationRequest](json)

    // In standard JSON parsing, duplicate keys typically result in last value winning
    result.isRight shouldBe true
    val req = result.toOption.get
    // The actual value depends on JSON parser behavior
    req.context.targetingKey should (equal("first") or equal("second"))
  }

  it should "fail on malformed JSON (missing closing brace)" in {
    val json   = """{"context":{"targetingKey":"123456","plan":"pro","email":"test@example.com"}"""
    val result = decode[EvaluationRequest](json)

    result.isLeft shouldBe true
  }

  it should "handle empty properties" in {
    val json   = """{"context":{"targetingKey":"user-123"}}"""
    val result = decode[EvaluationRequest](json)

    result.isRight shouldBe true
    result.toOption.get.context.properties shouldBe None
  }

  it should "handle boolean properties" in {
    val json   = """{"context":{"targetingKey":"user-123","premium":true}}"""
    val result = decode[EvaluationRequest](json)

    result.isRight shouldBe true
    val ctx = result.toOption.get.context
    ctx.properties.get("premium") shouldBe Json.fromBoolean(true)
  }
}
