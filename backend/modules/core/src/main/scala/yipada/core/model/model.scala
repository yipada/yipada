package yipada.core.model

import cats.data.NonEmptyList
import io.github.iltotore.iron.*
import io.github.iltotore.iron.constraint.collection.Empty

import java.util.Locale

type Key = Key.T
object Key extends RefinedType[String, DescribedAs[Not[Empty], "A Key must be non-empty"]]

/**
 * Iron constraint: the string is in normalized form (equal to its own trimmed,
 * lowercased value) and has a valid email shape: a single `@`, no whitespace, and a
 * dotted domain. Carried by [[Email]] so that every Email is guaranteed valid and
 * normalized, even the raw RefinedType constructors cannot bypass it.
 */
final class NormalizedEmail

object NormalizedEmail {
  inline given Constraint[String, NormalizedEmail] with {
    inline def test(inline value: String): Boolean =
      value == value.trim.toLowerCase(Locale.ROOT) &&
        value.matches("[^@\\s]+@[^@\\s]+[.][^@\\s]+")
    inline def message: String = "must be a valid, trimmed, lowercase email address"
  }
}

/**
 * A normalized, syntactically valid email address. The only normalizing constructor is
 * [[Email.fromString]]; the type-level constraint guarantees the value is trimmed,
 * lowercased, and shaped like an email.
 */
type Email = Email.T
object Email extends RefinedType[String, NormalizedEmail] {

  /** Trim and lowercase, then refine. Fails if the result is not a valid email. */
  def fromString(raw: String): Either[String, Email] =
    either(raw.trim.toLowerCase(Locale.ROOT))

  /**
   * Trim and lowercase, then refine; throws if the result is not a valid email. For
   * trusted contexts (database reads, test fixtures) where the input is known to be a
   * valid email.
   */
  def fromStringUnsafe(raw: String): Email =
    applyUnsafe(raw.trim.toLowerCase(Locale.ROOT))
}

enum FlagValueType {
  case Boolean
  case String
  case Integer
  case Decimal
  case Object
}

case class FeatureFlagData(
    key: Key,
    name: String,
    description: Option[String],
    flagValueType: FlagValueType,
)

case class FeatureFlag(
    id: FeatureFlagId,
    data: FeatureFlagData,
)

enum MatchType {
  case Equals
  case EqualsIgnoreCase
  case Contains
  case StartsWith
  case EndsWith
  case MatchesRegex
  case InSegment
  case NumberEquals
  case NumberGreaterThan
  case NumberGreaterThanOrEqual
  case NumberLessThan
  case NumberLessThanOrEqual
}

case class MatchCondition(
    key: String,
    value: String,
    matchType: MatchType,
)

enum RuleCondition {
  case MatchConditions(conditions: NonEmptyList[MatchCondition])
  case MatchSegment(segmentId: SegmentId)
}

case class MatchRule(
    condition: RuleCondition,
    flagValue: String,
)

case class Variant(
    name: String,
    value: String,
    percentage: Int,
)

case class Variants(
    variants: Seq[Variant],
    attribute: String,
)

case class FlagRules(
    enabled: Boolean,
    defaultValue: String,
    matchRules: Seq[MatchRule],
    variants: Option[Variants],
)

case class SegmentRule(
    conditions: Seq[MatchCondition]
)

case class SegmentData(
    name: String,
    description: Option[String],
    rules: Seq[SegmentRule],
)

case class Segment(
    id: SegmentId,
    data: SegmentData,
)

case class FlagEnabledStatus(
    flagId: FeatureFlagId,
    environmentId: EnvId,
    enabled: Boolean,
    hasTargetingRules: Boolean,
    hasRollout: Boolean,
)
