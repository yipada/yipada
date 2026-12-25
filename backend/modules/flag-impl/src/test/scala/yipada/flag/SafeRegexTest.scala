package yipada.flag

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class SafeRegexTest extends AnyFlatSpec with Matchers {

  "SafeRegex.matches" should "match valid patterns" in {
    SafeRegex.matches("ab+c", "abbbc") shouldBe true
    SafeRegex.matches("ab+c", "abd") shouldBe false
  }

  it should "treat an invalid pattern as non-matching instead of throwing" in {
    SafeRegex.matches("(", "anything") shouldBe false
    SafeRegex.isValid("(") shouldBe false
  }

  it should "abort catastrophic backtracking instead of hanging" in {
    SafeRegex.matches("(a+)+$", "a" * 40 + "!") shouldBe false
  }
}
