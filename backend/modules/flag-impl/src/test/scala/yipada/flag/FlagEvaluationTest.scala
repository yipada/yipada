package yipada.flag

import cats.Id
import cats.effect.Clock
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.prop.TableDrivenPropertyChecks
import yipada.core.model.{FlagValueType, MatchCondition, MatchType, SegmentRule, Variant, Variants}
import yipada.flag.cache.FlagCache
import yipada.flag.model.*
import yipada.metrics.Metrics

import java.util.concurrent.TimeUnit
import scala.concurrent.duration.FiniteDuration

class FlagEvaluationTest extends AnyFlatSpec with Matchers with TableDrivenPropertyChecks {

  // Clock instance for Id (synchronous tests)
  private given Clock[Id] with {
    def applicative                   = cats.catsInstancesForId
    def monotonic: Id[FiniteDuration] = FiniteDuration(System.nanoTime(), TimeUnit.NANOSECONDS)
    def realTime: Id[FiniteDuration]  = FiniteDuration(System.currentTimeMillis(), TimeUnit.MILLISECONDS)
  }

  private val noopCache: FlagCache[Id] = new FlagCache[Id] {
    def getEnvironmentByApiKey(k: String): Id[Option[Environment]]                                       = None
    def getOrLoadByApiKey(k: String, loader: String => Id[Option[Environment]]): Id[Option[Environment]] =
      getEnvironmentByApiKey(k).orElse(loader(k))
    def storeEnvironment(e: Environment): Id[Unit]  = ()
    def invalidateEnvironment(envId: Int): Id[Unit] = ()
    def getETag(k: String): Id[Option[String]]      = None
    def storeAll(e: List[Environment]): Id[Unit]    = ()
    def clear: Id[Unit]                             = ()
  }

  private val noopMetrics: Metrics[Id] = new Metrics[Id] {
    def flagEvaluationTotal(o: String, p: String, e: String, f: String, r: String): Id[Unit]    = ()
    def flagEvaluationDuration(o: String, p: String, e: String, f: String, d: Double): Id[Unit] = ()
    def flagCacheHit: Id[Unit]                                                                  = ()
    def flagCacheMiss: Id[Unit]                                                                 = ()
    def sseConnectionActive(o: String, p: String, e: String): Id[Unit]                          = ()
    def sseConnectionClosed(o: String, p: String, e: String): Id[Unit]                          = ()
  }

  private val noopOnRequest: (Environment, Boolean) => Id[Unit] = (_, _) => ()

  private val service = new FlagService(noopCache, noopMetrics, onRequest = noopOnRequest)

  private def mkCond(matchType: MatchType, key: String, value: String) =
    MatchCondition(key, value, matchType)

  private def mkIdentity(traits: (String, String)*) =
    Identity("u1", traits.toMap)

  // ==================== conditionMatches tests ====================

  private val conditionMatchCases = Table(
    ("description", "matchType", "condValue", "traitValue", "expected"),
    // Equals
    ("Equals exact match", MatchType.Equals, "v", "v", true),
    ("Equals different case", MatchType.Equals, "v", "V", false),
    ("Equals different value", MatchType.Equals, "v", "other", false),
    // EqualsIgnoreCase
    ("EqualsIgnoreCase same", MatchType.EqualsIgnoreCase, "abc", "abc", true),
    ("EqualsIgnoreCase upper", MatchType.EqualsIgnoreCase, "abc", "ABC", true),
    ("EqualsIgnoreCase mixed", MatchType.EqualsIgnoreCase, "abc", "AbC", true),
    ("EqualsIgnoreCase diff", MatchType.EqualsIgnoreCase, "abc", "xyz", false),
    // Contains
    ("Contains middle", MatchType.Contains, "bar", "foobarbaz", true),
    ("Contains start", MatchType.Contains, "foo", "foobar", true),
    ("Contains end", MatchType.Contains, "bar", "foobar", true),
    ("Contains absent", MatchType.Contains, "xyz", "foobarbaz", false),
    // StartsWith
    ("StartsWith prefix", MatchType.StartsWith, "foo", "foobar", true),
    ("StartsWith exact", MatchType.StartsWith, "foobar", "foobar", true),
    ("StartsWith non-prefix", MatchType.StartsWith, "bar", "foobar", false),
    // EndsWith
    ("EndsWith suffix", MatchType.EndsWith, "bar", "foobar", true),
    ("EndsWith exact", MatchType.EndsWith, "foobar", "foobar", true),
    ("EndsWith non-suffix", MatchType.EndsWith, "foo", "foobar", false),
    // MatchesRegex
    ("Regex digits", MatchType.MatchesRegex, "^\\d+$", "123", true),
    ("Regex email", MatchType.MatchesRegex, "^[a-z]+@[a-z]+\\.[a-z]+$", "test@example.com", true),
    ("Regex no match", MatchType.MatchesRegex, "^\\d+$", "abc", false),
    // InSegment (always false in conditionMatches - only in flag rules)
    ("InSegment always false", MatchType.InSegment, "1", "1", false),
    // NumberEquals
    ("NumberEquals int", MatchType.NumberEquals, "42", "42", true),
    ("NumberEquals decimal", MatchType.NumberEquals, "3.14", "3.14", true),
    ("NumberEquals equivalent", MatchType.NumberEquals, "10.0", "10", true),
    ("NumberEquals diff", MatchType.NumberEquals, "42", "43", false),
    // NumberGreaterThan
    ("NumberGT true", MatchType.NumberGreaterThan, "10", "15", true),
    ("NumberGT equal", MatchType.NumberGreaterThan, "10", "10", false),
    ("NumberGT less", MatchType.NumberGreaterThan, "10", "5", false),
    // NumberGreaterThanOrEqual
    ("NumberGTE greater", MatchType.NumberGreaterThanOrEqual, "10", "15", true),
    ("NumberGTE equal", MatchType.NumberGreaterThanOrEqual, "10", "10", true),
    ("NumberGTE less", MatchType.NumberGreaterThanOrEqual, "10", "5", false),
    // NumberLessThan
    ("NumberLT true", MatchType.NumberLessThan, "10", "5", true),
    ("NumberLT equal", MatchType.NumberLessThan, "10", "10", false),
    ("NumberLT greater", MatchType.NumberLessThan, "10", "15", false),
    // NumberLessThanOrEqual
    ("NumberLTE less", MatchType.NumberLessThanOrEqual, "10", "5", true),
    ("NumberLTE equal", MatchType.NumberLessThanOrEqual, "10", "10", true),
    ("NumberLTE greater", MatchType.NumberLessThanOrEqual, "10", "15", false),
    // Edge cases
    ("missing trait", MatchType.Equals, "v", "MISSING_TRAIT", false),
    ("empty strings equal", MatchType.Equals, "", "", true),
    ("empty contains", MatchType.Contains, "", "anything", true),
  )

  "conditionMatches" should "handle all match types correctly" in
    forAll(conditionMatchCases) { (desc, matchType, condValue, traitValue, expected) =>
      withClue(s"$desc: ") {
        val identity =
          if traitValue == "MISSING_TRAIT" then mkIdentity("other" -> "x")
          else mkIdentity("k"                                      -> traitValue)
        val key = if traitValue == "MISSING_TRAIT" then "missing" else "k"
        service.conditionMatches(mkCond(matchType, key, condValue), identity) shouldBe expected
      }
    }

  // ==================== segmentRuleMatches tests ====================

  "segmentRuleMatches" should "match when single condition matches" in {
    val rule = SegmentRule(Seq(MatchCondition("a", "1", MatchType.Equals)))
    service.segmentRuleMatches(rule, mkIdentity("a" -> "1")) shouldBe true
  }

  it should "not match when single condition fails" in {
    val rule = SegmentRule(Seq(MatchCondition("a", "1", MatchType.Equals)))
    service.segmentRuleMatches(rule, mkIdentity("a" -> "2")) shouldBe false
  }

  it should "match when all conditions match (AND logic)" in {
    val rule = SegmentRule(
      Seq(
        MatchCondition("a", "1", MatchType.Equals),
        MatchCondition("b", "2", MatchType.Equals),
      )
    )
    service.segmentRuleMatches(rule, mkIdentity("a" -> "1", "b" -> "2")) shouldBe true
  }

  it should "not match when first condition fails" in {
    val rule = SegmentRule(
      Seq(
        MatchCondition("a", "1", MatchType.Equals),
        MatchCondition("b", "2", MatchType.Equals),
      )
    )
    service.segmentRuleMatches(rule, mkIdentity("a" -> "wrong", "b" -> "2")) shouldBe false
  }

  it should "not match when second condition fails" in {
    val rule = SegmentRule(
      Seq(
        MatchCondition("a", "1", MatchType.Equals),
        MatchCondition("b", "2", MatchType.Equals),
      )
    )
    service.segmentRuleMatches(rule, mkIdentity("a" -> "1", "b" -> "wrong")) shouldBe false
  }

  it should "not match when all conditions fail" in {
    val rule = SegmentRule(
      Seq(
        MatchCondition("a", "1", MatchType.Equals),
        MatchCondition("b", "2", MatchType.Equals),
      )
    )
    service.segmentRuleMatches(rule, mkIdentity("a" -> "wrong", "b" -> "wrong")) shouldBe false
  }

  it should "match empty conditions (vacuous truth)" in {
    service.segmentRuleMatches(SegmentRule(Seq.empty), mkIdentity()) shouldBe true
    service.segmentRuleMatches(SegmentRule(Seq.empty), mkIdentity("any" -> "thing")) shouldBe true
  }

  it should "handle multiple conditions with different match types" in {
    val rule = SegmentRule(
      Seq(
        MatchCondition("country", "Sweden", MatchType.Equals),
        MatchCondition("email", "@company.com", MatchType.Contains),
        MatchCondition("age", "18", MatchType.NumberGreaterThan),
      )
    )
    service.segmentRuleMatches(
      rule,
      mkIdentity("country" -> "Sweden", "email" -> "user@company.com", "age" -> "25"),
    ) shouldBe true
    service.segmentRuleMatches(
      rule,
      mkIdentity("country" -> "Sweden", "email" -> "user@company.com", "age" -> "15"),
    ) shouldBe false
  }

  // ==================== isInSegment tests ====================

  "isInSegment" should "match when first rule matches (OR logic)" in {
    val segment = Segment(
      1,
      Seq(
        SegmentRule(Seq(MatchCondition("tier", "premium", MatchType.Equals))),
        SegmentRule(Seq(MatchCondition("tier", "enterprise", MatchType.Equals))),
      ),
    )
    service.isInSegment(1, mkIdentity("tier" -> "premium"), Seq(segment)) shouldBe true
  }

  it should "match when second rule matches (OR logic)" in {
    val segment = Segment(
      1,
      Seq(
        SegmentRule(Seq(MatchCondition("tier", "premium", MatchType.Equals))),
        SegmentRule(Seq(MatchCondition("tier", "enterprise", MatchType.Equals))),
      ),
    )
    service.isInSegment(1, mkIdentity("tier" -> "enterprise"), Seq(segment)) shouldBe true
  }

  it should "not match when no rules match" in {
    val segment = Segment(
      1,
      Seq(
        SegmentRule(Seq(MatchCondition("tier", "premium", MatchType.Equals))),
        SegmentRule(Seq(MatchCondition("tier", "enterprise", MatchType.Equals))),
      ),
    )
    service.isInSegment(1, mkIdentity("tier" -> "basic"), Seq(segment)) shouldBe false
  }

  it should "not match with empty rules" in {
    val segment = Segment(1, Seq.empty)
    service.isInSegment(1, mkIdentity("any" -> "thing"), Seq(segment)) shouldBe false
  }

  it should "not match when segment not found" in {
    val segment = Segment(1, Seq(SegmentRule(Seq(MatchCondition("k", "v", MatchType.Equals)))))
    service.isInSegment(999, mkIdentity("k" -> "v"), Seq(segment)) shouldBe false
  }

  it should "not match with empty segments list" in {
    service.isInSegment(1, mkIdentity("any" -> "thing"), Seq.empty) shouldBe false
  }

  it should "find correct segment among multiple" in {
    val segment1 = Segment(1, Seq(SegmentRule(Seq(MatchCondition("group", "a", MatchType.Equals)))))
    val segment2 = Segment(2, Seq(SegmentRule(Seq(MatchCondition("group", "b", MatchType.Equals)))))
    val segment3 = Segment(3, Seq(SegmentRule(Seq(MatchCondition("group", "c", MatchType.Equals)))))

    service.isInSegment(2, mkIdentity("group" -> "b"), Seq(segment1, segment2, segment3)) shouldBe true
    service.isInSegment(2, mkIdentity("group" -> "a"), Seq(segment1, segment2, segment3)) shouldBe false
  }

  it should "handle complex segment with AND within rules and OR between rules" in {
    // Segment matches: (tier=premium AND country=Sweden) OR (tier=enterprise)
    val segment = Segment(
      1,
      Seq(
        SegmentRule(
          Seq(
            MatchCondition("tier", "premium", MatchType.Equals),
            MatchCondition("country", "Sweden", MatchType.Equals),
          )
        ),
        SegmentRule(Seq(MatchCondition("tier", "enterprise", MatchType.Equals))),
      ),
    )

    // Matches first rule (both conditions)
    service.isInSegment(1, mkIdentity("tier" -> "premium", "country" -> "Sweden"), Seq(segment)) shouldBe true
    // Matches second rule
    service.isInSegment(1, mkIdentity("tier" -> "enterprise"), Seq(segment)) shouldBe true
    // Premium but wrong country - no match
    service.isInSegment(1, mkIdentity("tier" -> "premium", "country" -> "Norway"), Seq(segment)) shouldBe false
    // Basic tier - no match
    service.isInSegment(1, mkIdentity("tier" -> "basic", "country" -> "Sweden"), Seq(segment)) shouldBe false
  }

  // ==================== evaluateFlag tests ====================

  private def mkFlag(
      key: String = "test-flag",
      rules: Seq[FlagRule] = Seq.empty,
      variants: Option[Variants] = None,
      enabled: Boolean = true,
  ) = Flag(key, FlagValueType.String, "default", rules, variants, enabled)

  "evaluateFlag" should "return Disabled for disabled flag" in {
    service.evaluateFlag(mkFlag(enabled = false), mkIdentity(), Seq.empty) shouldBe EvalResult.Disabled
  }

  it should "return Disabled for disabled flag even with matching rules" in {
    val rules = Seq(FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("a", "1", MatchType.Equals))), "value"))
    service.evaluateFlag(
      mkFlag(enabled = false, rules = rules),
      mkIdentity("a" -> "1"),
      Seq.empty,
    ) shouldBe EvalResult.Disabled
  }

  it should "return Default when no rules match and no variants" in {
    service.evaluateFlag(mkFlag(), mkIdentity(), Seq.empty) shouldBe EvalResult.Default
  }

  it should "return Default when rules don't match" in {
    val rules = Seq(FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("a", "1", MatchType.Equals))), "value"))
    service.evaluateFlag(mkFlag(rules = rules), mkIdentity("a" -> "other"), Seq.empty) shouldBe EvalResult.Default
  }

  it should "return Rule with index 0 for first matching rule" in {
    val rules = Seq(
      FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("a", "1", MatchType.Equals))), "first"),
      FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("b", "2", MatchType.Equals))), "second"),
    )
    service.evaluateFlag(mkFlag(rules = rules), mkIdentity("a" -> "1"), Seq.empty) shouldBe EvalResult.Rule("first", 0)
  }

  it should "return Rule with index 1 for second matching rule" in {
    val rules = Seq(
      FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("a", "1", MatchType.Equals))), "first"),
      FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("b", "2", MatchType.Equals))), "second"),
    )
    service.evaluateFlag(mkFlag(rules = rules), mkIdentity("b" -> "2"), Seq.empty) shouldBe EvalResult.Rule("second", 1)
  }

  it should "return first matching rule when multiple match" in {
    val rules = Seq(
      FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("a", "1", MatchType.Equals))), "first"),
      FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("a", "1", MatchType.Equals))), "second"),
    )
    service.evaluateFlag(mkFlag(rules = rules), mkIdentity("a" -> "1"), Seq.empty) shouldBe EvalResult.Rule("first", 0)
  }

  it should "return Variant when variant matches" in {
    val flag = mkFlag(variants = Some(Variants(Seq(Variant("v1", "val", 100)), "uid")))
    service.evaluateFlag(flag, mkIdentity("uid" -> "test"), Seq.empty) shouldBe EvalResult.Variant("val", "v1")
  }

  it should "return Default when variant attribute missing" in {
    val flag = mkFlag(variants = Some(Variants(Seq(Variant("v1", "val", 100)), "uid")))
    service.evaluateFlag(flag, mkIdentity("other" -> "test"), Seq.empty) shouldBe EvalResult.Default
  }

  it should "prefer rule over variant" in {
    val rule = FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("vip", "true", MatchType.Equals))), "rule-val")
    val flag = mkFlag(rules = Seq(rule), variants = Some(Variants(Seq(Variant("v1", "var-val", 100)), "uid")))
    service.evaluateFlag(flag, mkIdentity("vip" -> "true", "uid" -> "test"), Seq.empty) shouldBe EvalResult.Rule(
      "rule-val",
      0,
    )
  }

  it should "fall through to variant when rule doesn't match" in {
    val rule = FlagRule(FlagRuleCondition.Conditions(Seq(MatchCondition("vip", "true", MatchType.Equals))), "rule-val")
    val flag = mkFlag(rules = Seq(rule), variants = Some(Variants(Seq(Variant("v1", "var-val", 100)), "uid")))
    service.evaluateFlag(flag, mkIdentity("vip" -> "false", "uid" -> "test"), Seq.empty) shouldBe EvalResult.Variant(
      "var-val",
      "v1",
    )
  }

  it should "evaluate segment-based rule" in {
    val segment = Segment(1, Seq(SegmentRule(Seq(MatchCondition("beta", "true", MatchType.Equals)))))
    val rule    = FlagRule(FlagRuleCondition.Segment(1), "beta-value")
    val flag    = mkFlag(rules = Seq(rule))

    service.evaluateFlag(flag, mkIdentity("beta" -> "true"), Seq(segment)) shouldBe EvalResult.Rule("beta-value", 0)
    service.evaluateFlag(flag, mkIdentity("beta" -> "false"), Seq(segment)) shouldBe EvalResult.Default
  }

  // ==================== Result mapping tests ====================

  "resultToValue" should "return None for Disabled" in {
    service.resultToValue(EvalResult.Disabled) shouldBe None
  }

  it should "return Some for Rule" in {
    service.resultToValue(EvalResult.Rule("val", 0)) shouldBe Some("val")
  }

  it should "return Some for Variant" in {
    service.resultToValue(EvalResult.Variant("val", "name")) shouldBe Some("val")
  }

  it should "return None for Default" in {
    service.resultToValue(EvalResult.Default) shouldBe None
  }

  "resultToReason" should "return DISABLED for Disabled" in {
    service.resultToReason(EvalResult.Disabled) shouldBe "DISABLED"
  }

  it should "return TARGETING_MATCH for Rule" in {
    service.resultToReason(EvalResult.Rule("val", 0)) shouldBe "TARGETING_MATCH"
  }

  it should "return SPLIT for Variant" in {
    service.resultToReason(EvalResult.Variant("val", "name")) shouldBe "SPLIT"
  }

  it should "return DEFAULT for Default" in {
    service.resultToReason(EvalResult.Default) shouldBe "DEFAULT"
  }

  "resultToVariant" should "return None for Disabled" in {
    service.resultToVariant(EvalResult.Disabled) shouldBe None
  }

  it should "return rule-N for Rule" in {
    service.resultToVariant(EvalResult.Rule("val", 0)) shouldBe Some("rule-0")
    service.resultToVariant(EvalResult.Rule("val", 5)) shouldBe Some("rule-5")
  }

  it should "return variant name for Variant" in {
    service.resultToVariant(EvalResult.Variant("val", "control")) shouldBe Some("control")
    service.resultToVariant(EvalResult.Variant("val", "treatment-a")) shouldBe Some("treatment-a")
  }

  it should "return default for Default" in {
    service.resultToVariant(EvalResult.Default) shouldBe Some("default")
  }

  "resultLabel" should "return correct labels for metrics" in {
    service.resultLabel(EvalResult.Disabled) shouldBe "disabled"
    service.resultLabel(EvalResult.Rule("v", 0)) shouldBe "rule"
    service.resultLabel(EvalResult.Variant("v", "n")) shouldBe "variant"
    service.resultLabel(EvalResult.Default) shouldBe "default"
  }
}
