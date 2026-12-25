package yipada.admin.auth

import org.scalacheck.Gen
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.scalacheck.ScalaCheckPropertyChecks

class PasswordPolicyTest extends AnyFlatSpec with Matchers with ScalaCheckPropertyChecks {

  // ==========================================================================
  // Generators
  // ==========================================================================

  /** Generator for a valid password that meets all requirements. */
  val validPasswordGen: Gen[String] = for {
    // Ensure at least one of each required character type
    upper <- Gen.alphaUpperChar
    lower <- Gen.alphaLowerChar
    digit <- Gen.numChar
    // Fill the rest with random valid characters (total 8-72 chars)
    extraLen <- Gen.choose(5, 69) // 3 required + 5-69 extra = 8-72 total
    extra    <- Gen.listOfN(extraLen, Gen.oneOf(Gen.alphaUpperChar, Gen.alphaLowerChar, Gen.numChar))
    // Shuffle to randomize position
    allChars = scala.util.Random.shuffle(upper :: lower :: digit :: extra)
  } yield allChars.mkString

  /** Generator for a password missing uppercase letters. */
  val noUppercaseGen: Gen[String] = for {
    len   <- Gen.choose(8, 72)
    chars <- Gen.listOfN(len, Gen.oneOf(Gen.alphaLowerChar, Gen.numChar))
  } yield chars.mkString

  /** Generator for a password missing lowercase letters. */
  val noLowercaseGen: Gen[String] = for {
    len   <- Gen.choose(8, 72)
    chars <- Gen.listOfN(len, Gen.oneOf(Gen.alphaUpperChar, Gen.numChar))
  } yield chars.mkString

  /** Generator for a password missing digits. */
  val noDigitGen: Gen[String] = for {
    len   <- Gen.choose(8, 72)
    chars <- Gen.listOfN(len, Gen.alphaChar)
  } yield {
    // Ensure we have both upper and lower
    val result = chars.mkString
    if result.exists(_.isUpper) && result.exists(_.isLower) then result
    else result.updated(0, 'A').updated(1, 'a')
  }

  /** Generator for a password that's too short. */
  val tooShortGen: Gen[String] = for {
    len   <- Gen.choose(1, 7)
    chars <- Gen.listOfN(len, Gen.alphaNumChar)
  } yield chars.mkString

  /** Generator for a password that's too long. */
  val tooLongGen: Gen[String] = for {
    len   <- Gen.choose(73, 150)
    chars <- Gen.listOfN(len, Gen.alphaNumChar)
  } yield chars.mkString

  // ==========================================================================
  // Property-based tests
  // ==========================================================================

  "PasswordPolicy.validate" should "accept any password meeting all requirements" in
    forAll(validPasswordGen) { password =>
      PasswordPolicy.validate(password) shouldBe Right(())
    }

  it should "reject any password missing uppercase letters" in
    forAll(noUppercaseGen) { password =>
      whenever(!password.exists(_.isUpper)) {
        PasswordPolicy.validate(password) shouldBe Left("Password must contain at least one uppercase letter")
      }
    }

  it should "reject any password missing lowercase letters" in
    forAll(noLowercaseGen) { password =>
      whenever(!password.exists(_.isLower)) {
        PasswordPolicy.validate(password) shouldBe Left("Password must contain at least one lowercase letter")
      }
    }

  it should "reject any password missing digits" in
    forAll(noDigitGen) { password =>
      whenever(!password.exists(_.isDigit) && password.exists(_.isUpper) && password.exists(_.isLower)) {
        PasswordPolicy.validate(password) shouldBe Left("Password must contain at least one digit")
      }
    }

  it should "reject any password shorter than 8 characters" in
    forAll(tooShortGen) { password =>
      whenever(password.length < 8) {
        PasswordPolicy.validate(password) shouldBe Left("Password must be at least 8 characters")
      }
    }

  it should "reject any password longer than 72 characters" in
    forAll(tooLongGen) { password =>
      whenever(password.length > 72) {
        PasswordPolicy.validate(password) shouldBe Left("Password must be at most 72 characters")
      }
    }

  // ==========================================================================
  // Edge case tests
  // ==========================================================================

  it should "accept exactly 8 characters (minimum)" in {
    PasswordPolicy.validate("Abcdef1!") shouldBe Right(())
  }

  it should "accept exactly 72 characters (maximum)" in {
    val password = "A" + "a" * 70 + "1"
    password.length shouldBe 72
    PasswordPolicy.validate(password) shouldBe Right(())
  }

  it should "reject exactly 7 characters (just under minimum)" in {
    PasswordPolicy.validate("Abcde1!") shouldBe Left("Password must be at least 8 characters")
  }

  it should "reject exactly 73 characters (just over maximum)" in {
    val password = "A" + "a" * 71 + "1"
    password.length shouldBe 73
    PasswordPolicy.validate(password) shouldBe Left("Password must be at most 72 characters")
  }

  it should "reject empty password" in {
    PasswordPolicy.validate("") shouldBe Left("Password must be at least 8 characters")
  }

  // ==========================================================================
  // Validation order tests (first failing rule wins)
  // ==========================================================================

  it should "check length before character requirements" in {
    // Short password with no uppercase - should fail on length first
    PasswordPolicy.validate("abc1") shouldBe Left("Password must be at least 8 characters")
  }

  it should "check max length before character requirements" in {
    // Long password with no uppercase - should fail on max length first
    val longLowercase = "a" * 100
    PasswordPolicy.validate(longLowercase) shouldBe Left("Password must be at most 72 characters")
  }

  // ==========================================================================
  // Requirements description test
  // ==========================================================================

  "PasswordPolicy.requirements" should "describe all requirements" in {
    PasswordPolicy.requirements should include("8")
    PasswordPolicy.requirements should include("72")
    PasswordPolicy.requirements should include("uppercase")
    PasswordPolicy.requirements should include("lowercase")
    PasswordPolicy.requirements should include("digit")
  }
}
