package yipada.core

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class EncryptionServiceTest extends AnyFlatSpec with Matchers {

  private val testKey = "ZGV2LWVuY3J5cHRpb24ta2V5LWV4YWN0bHktMzJieSE="
  private val enc     = EncryptionService.fromKey(testKey)

  "EncryptionService" should "round-trip encrypt and decrypt" in {
    val plaintext = "yip_abc123-secret-token"
    val encrypted = enc.encrypt(plaintext)
    enc.decrypt(encrypted) shouldBe plaintext
  }

  it should "produce ciphertext with v1: prefix" in {
    val encrypted = enc.encrypt("hello")
    encrypted should startWith("v1:")
  }

  it should "produce different ciphertext for same input (nondeterministic)" in {
    val a = enc.encrypt("same-input")
    val b = enc.encrypt("same-input")
    a should not be b
    enc.decrypt(a) shouldBe enc.decrypt(b)
  }

  it should "handle empty strings" in {
    val encrypted = enc.encrypt("")
    enc.decrypt(encrypted) shouldBe ""
  }

  it should "handle unicode content" in {
    val plaintext = """{"webhookUrl":"https://hooks.slack.com/T123/B456","teamName":"Tëst Tëam"}"""
    enc.decrypt(enc.encrypt(plaintext)) shouldBe plaintext
  }

  it should "reject invalid key length" in {
    val shortKey = java.util.Base64.getEncoder.encodeToString(new Array[Byte](16))
    an[IllegalArgumentException] should be thrownBy EncryptionService.fromKey(shortKey)
  }

  it should "reject ciphertext with unknown version prefix" in {
    an[IllegalArgumentException] should be thrownBy enc.decrypt("v2:AAAA")
  }
}
