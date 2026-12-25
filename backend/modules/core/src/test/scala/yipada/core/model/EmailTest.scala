package yipada.core.model

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class EmailTest extends AnyFlatSpec with Matchers {

  "Email.fromString" should "lowercase the address" in {
    Email.fromStringUnsafe("Bob@Example.COM").value shouldBe "bob@example.com"
  }

  it should "trim surrounding whitespace" in {
    Email.fromStringUnsafe("  alice@example.com  ").value shouldBe "alice@example.com"
  }

  it should "trim and lowercase together" in {
    Email.fromStringUnsafe(" Carol@Example.Com ").value shouldBe "carol@example.com"
  }

  it should "reject a blank string" in {
    Email.fromString("") shouldBe a[Left[?, ?]]
    Email.fromString("   ") shouldBe a[Left[?, ?]]
  }

  it should "accept a normal address" in {
    Email.fromString("dave@example.com") shouldBe a[Right[?, ?]]
  }

  it should "reject a string with no @ sign" in {
    Email.fromString("notanemail") shouldBe a[Left[?, ?]]
  }

  it should "reject a domain with no dot" in {
    Email.fromString("bob@localhost") shouldBe a[Left[?, ?]]
  }

  it should "reject a string with internal whitespace" in {
    Email.fromString("bob smith@example.com") shouldBe a[Left[?, ?]]
  }

  it should "reject multiple @ signs" in {
    Email.fromString("bob@@example.com") shouldBe a[Left[?, ?]]
  }

  it should "reject a missing local part" in {
    Email.fromString("@example.com") shouldBe a[Left[?, ?]]
  }

  it should "reject a trailing dot with no TLD" in {
    Email.fromString("bob@example.") shouldBe a[Left[?, ?]]
  }

  "Email.either" should "reject a non-normalized string" in {
    // The raw RefinedType constructor cannot bypass normalization: the constraint
    // itself requires the value to already be lowercase and whitespace-free.
    Email.either("Bob@Example.com") shouldBe a[Left[?, ?]]
    Email.either(" bob@example.com ") shouldBe a[Left[?, ?]]
  }

  it should "reject a malformed but normalized string" in {
    // The constraint enforces email shape too, so even the raw constructor rejects a
    // value that is lowercase and trimmed but not a valid email.
    Email.either("notanemail") shouldBe a[Left[?, ?]]
  }

  it should "accept an already-normalized string" in {
    Email.either("bob@example.com").toOption.map(_.value) shouldBe Some("bob@example.com")
  }
}
