package yipada.flag

import cats.Monad
import cats.effect.Clock
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import cats.syntax.traverse.*
import io.circe.Json
import yipada.core.Crypto
import yipada.core.model.{FlagValueType, MatchCondition, MatchType, SegmentRule, Variant, Variants}
import yipada.flag.cache.FlagCache
import yipada.flag.model.{
  BulkEvaluationSuccess,
  ErrorCode,
  EvaluationContext,
  EvaluationFailure,
  EvaluationResult,
  EvaluationSuccess,
  Flag as ReadFlag,
  FlagRule,
  FlagRuleCondition,
  Identity,
  OFREPError,
  Reason,
  SdkTelemetry,
  Segment,
}
import yipada.metrics.Metrics

import scala.concurrent.duration.FiniteDuration

private[flag] enum EvalResult {
  case Disabled
  case Rule(value: String, ruleIndex: Int)
  case Variant(value: String, variantName: String)
  case Default
}

class FlagService[F[_]: Monad: Clock](
    flagCache: FlagCache[F],
    metrics: Metrics[F],
    loader: Option[String => F[Option[yipada.flag.model.Environment]]] = None,
    onEvaluation: Option[(Int, Set[String]) => F[Unit]] = None,     // (projectId, keys) => record observed keys
    onTelemetry: Option[(Int, SdkTelemetry) => F[Unit]] = None,     // (projectId, telemetry) => record SDK telemetry
    onRequest: (yipada.flag.model.Environment, Boolean) => F[Unit], // (env, isBulk) => record request
    onApiKeyUsed: Option[String => F[Unit]] = None, // apiKey => record last use (called on cache hits too)
) {

  /** Measure execution time of an effectful computation using Clock[F] */
  private def timed[A](fa: F[A]): F[(A, FiniteDuration)] =
    Clock[F].monotonic.flatMap { start =>
      fa.flatMap { a =>
        Clock[F].monotonic.map(end => (a, end - start))
      }
    }

  private def compareNumbers(traitValue: String, conditionValue: String)(
      compare: (Double, Double) => Boolean
  ): Boolean =
    (for {
      tv <- traitValue.toDoubleOption
      cv <- conditionValue.toDoubleOption
    } yield compare(tv, cv)).getOrElse(false)

  // A segment rule matches if ALL its conditions match (AND logic)
  private[flag] def segmentRuleMatches(rule: SegmentRule, identity: Identity): Boolean =
    rule.conditions.forall(c => conditionMatches(c, identity))

  // A user is in a segment if ANY of its rules match (OR logic between rules)
  private[flag] def isInSegment(segmentId: Int, identity: Identity, segments: Seq[Segment]): Boolean =
    segments.find(_.id == segmentId).exists { segment =>
      segment.rules.exists(rule => segmentRuleMatches(rule, identity))
    }

  private[flag] def conditionMatches(condition: MatchCondition, identity: Identity): Boolean =
    identity.traits.get(condition.key).exists { v =>
      condition.matchType match {
        case MatchType.Equals                   => v == condition.value
        case MatchType.EqualsIgnoreCase         => v.equalsIgnoreCase(condition.value)
        case MatchType.Contains                 => v.contains(condition.value)
        case MatchType.StartsWith               => v.startsWith(condition.value)
        case MatchType.EndsWith                 => v.endsWith(condition.value)
        case MatchType.MatchesRegex             => SafeRegex.matches(condition.value, v)
        case MatchType.InSegment                => false // Conditions don't support InSegment
        case MatchType.NumberEquals             => compareNumbers(v, condition.value)(_ == _)
        case MatchType.NumberGreaterThan        => compareNumbers(v, condition.value)(_ > _)
        case MatchType.NumberGreaterThanOrEqual => compareNumbers(v, condition.value)(_ >= _)
        case MatchType.NumberLessThan           => compareNumbers(v, condition.value)(_ < _)
        case MatchType.NumberLessThanOrEqual    => compareNumbers(v, condition.value)(_ <= _)
      }
    }

  extension (rule: FlagRule) {
    private def matches(identity: Identity, segments: Seq[Segment]): Boolean =
      rule.condition match {
        case FlagRuleCondition.Segment(segmentId)     => isInSegment(segmentId, identity, segments)
        case FlagRuleCondition.Conditions(conditions) => conditions.forall(c => conditionMatches(c, identity))
      }
  }

  private def selectVariant(identity: Identity, variants: Variants, flagKey: String): Option[Variant] = {
    // Use targetingKey (identity.id) if attribute is "targetingKey", otherwise use the specified attribute from traits
    // Skip percentage rollout when targeting key is required but missing (empty)
    val attrValueOpt =
      if variants.attribute == "targetingKey" then if identity.id.isEmpty then None else Some(identity.id)
      else identity.traits.get(variants.attribute)

    attrValueOpt.flatMap { attrValue =>
      // Hash includes flag key for independent variant assignment per flag
      val hash = Math.abs((flagKey + attrValue).hashCode % 100)
      // Find which variant bucket the hash falls into
      val cumulativeBounds = variants.variants.scanLeft(0)((acc, v) => acc + v.percentage).drop(1)
      variants.variants
        .zip(cumulativeBounds)
        .find { case (_, cumulative) =>
          hash < cumulative
        }
        .map(_._1)
    }
  }

  private[flag] def evaluateFlag(flag: ReadFlag, identity: Identity, segments: Seq[Segment]): EvalResult =
    if !flag.enabled then EvalResult.Disabled
    else
      // 1. Check match rules first (explicit targeting wins)
      flag.rules.zipWithIndex.find((r, _) => r.matches(identity, segments)) match {
        case Some((rule, idx)) => EvalResult.Rule(rule.flagValue, idx)
        case None              =>
          // 2. Check variant allocation
          flag.variants
            .flatMap(v => selectVariant(identity, v, flag.key))
            .map(v => EvalResult.Variant(v.value, v.name))
            .getOrElse {
              // 3. No variant matched, use default
              EvalResult.Default
            }
      }

  private[flag] def resultToValue(result: EvalResult): Option[String] = result match {
    case EvalResult.Disabled      => None
    case EvalResult.Rule(v, _)    => Some(v)
    case EvalResult.Variant(v, _) => Some(v)
    case EvalResult.Default       => None
  }

  private[flag] def resultLabel(result: EvalResult): String = result match {
    case EvalResult.Disabled      => "disabled"
    case EvalResult.Rule(_, _)    => "rule"
    case EvalResult.Variant(_, _) => "variant"
    case EvalResult.Default       => "default"
  }

  // OpenFeature standard reason codes
  private[flag] def resultToReason(result: EvalResult): String = result match {
    case EvalResult.Disabled      => "DISABLED"
    case EvalResult.Rule(_, _)    => "TARGETING_MATCH"
    case EvalResult.Variant(_, _) => "SPLIT"
    case EvalResult.Default       => "DEFAULT"
  }

  private[flag] def resultToVariant(result: EvalResult): Option[String] = result match {
    case EvalResult.Rule(_, idx)     => Some(s"rule-$idx")
    case EvalResult.Variant(_, name) => Some(name)
    case EvalResult.Default          => Some("default")
    case _                           => None
  }

  // ==================== OFREP Methods ====================

  /** Convert OFREP EvaluationContext to internal Identity */
  private def contextToIdentity(ctx: EvaluationContext): Identity = {
    val traits = ctx.properties
      .getOrElse(Map.empty)
      .map { case (k, v) =>
        // Convert Json values to strings for trait matching
        k -> v.asString.getOrElse(v.noSpaces)
      } + ("targetingKey" -> ctx.targetingKey)
    Identity(ctx.targetingKey, traits)
  }

  /** Convert a string value to typed Json based on flag type */
  private def valueToJson(value: String, flagType: FlagValueType): Json =
    flagType match {
      case FlagValueType.Boolean => Json.fromBoolean(value.toBooleanOption.getOrElse(false))
      case FlagValueType.Integer => Json.fromInt(value.toIntOption.getOrElse(0))
      case FlagValueType.Decimal => Json.fromDoubleOrNull(value.toDoubleOption.getOrElse(0.0))
      case FlagValueType.String  => Json.fromString(value)
      case FlagValueType.Object  => io.circe.parser.parse(value).getOrElse(Json.obj())
    }

  /** Convert EvalResult to OFREP reason code */
  private def evalResultToReason(result: EvalResult): String = result match {
    case EvalResult.Disabled      => Reason.Disabled
    case EvalResult.Rule(_, _)    => Reason.TargetingMatch
    case EvalResult.Variant(_, _) => Reason.Split
    case EvalResult.Default       => Reason.Default
  }

  // Loader function that returns None if no loader is configured
  private val noopLoader: String => F[Option[yipada.flag.model.Environment]] =
    _ => Monad[F].pure(None)

  /** Record observed context keys if callback is configured */
  private def recordObservedKeys(env: yipada.flag.model.Environment, ctx: EvaluationContext): F[Unit] =
    onEvaluation match {
      case Some(callback) =>
        val keys = ctx.properties.map(_.keySet).getOrElse(Set.empty)
        if keys.nonEmpty then callback(env.projectId, keys)
        else Monad[F].pure(())
      case None => Monad[F].pure(())
    }

  /** Record SDK telemetry if callback is configured */
  private def recordTelemetry(
      env: yipada.flag.model.Environment,
      telemetry: SdkTelemetry,
  ): F[Unit] =
    onTelemetry match {
      case Some(callback) => callback(env.projectId, telemetry)
      case None           => Monad[F].pure(())
    }

  private def recordKeyUse(apiKey: String): F[Unit] =
    onApiKeyUsed.fold(Monad[F].unit)(_(apiKey))

  /** Record request metrics */
  private def recordRequest(env: yipada.flag.model.Environment, isBulk: Boolean): F[Unit] =
    onRequest(env, isBulk)

  /** OFREP: Evaluate a single flag */
  def evaluateFlagOFREP(
      apiKey: String,
      flagKey: String,
      ctx: EvaluationContext,
      telemetry: SdkTelemetry,
  ): F[Either[OFREPError, EvaluationSuccess]] = {
    val identity        = contextToIdentity(ctx)
    val hashedKey       = Crypto.sha256(apiKey)
    val effectiveLoader = loader.getOrElse(noopLoader)
    val hashAwareLoader = (_: String) => effectiveLoader(apiKey)
    timed(flagCache.getOrLoadByApiKey(hashedKey, hashAwareLoader)).flatMap { case (cacheResult, duration) =>
      cacheResult match {
        case Some(env) =>
          recordObservedKeys(env, ctx) >> recordTelemetry(env, telemetry) >> recordKeyUse(apiKey) >> recordRequest(
            env,
            isBulk = false,
          ) >> metrics.flagCacheHit >> (env.flags.find(
            _.key == flagKey
          ) match {
            case Some(flag) =>
              val result = evaluateFlag(flag, identity, env.segments)
              // For disabled flags, omit value to signal codeDefaultFlag per OFREP spec
              val jsonValOpt = result match {
                case EvalResult.Disabled => None
                case _ => Some(valueToJson(resultToValue(result).getOrElse(flag.defaultValue), flag.valueType))
              }
              val reason          = evalResultToReason(result)
              val variant         = resultToVariant(result)
              val metadata        = Some(Map("flagType" -> Json.fromString(flag.valueType.toString.toLowerCase)))
              val durationSeconds = duration.toNanos / 1e9
              metrics.flagEvaluationDuration(
                env.organizationId.toString,
                env.projectName,
                env.name,
                flag.key,
                durationSeconds,
              ) >>
                metrics
                  .flagEvaluationTotal(
                    env.organizationId.toString,
                    env.projectName,
                    env.name,
                    flag.key,
                    resultLabel(result),
                  )
                  .as(Right(EvaluationSuccess(flag.key, jsonValOpt, reason, variant, metadata)))
            case None =>
              Monad[F].pure(
                Left(
                  OFREPError.NotFound(
                    EvaluationFailure(flagKey, ErrorCode.FlagNotFound, Some(s"Flag '$flagKey' not found"))
                  )
                )
              )
          })
        case None =>
          metrics.flagCacheMiss.as(Left(OFREPError.Unauthorized))
      }
    }
  }

  /** OFREP: Evaluate all flags */
  def evaluateFlagsOFREP(
      apiKey: String,
      ctx: EvaluationContext,
      telemetry: SdkTelemetry,
  ): F[Either[OFREPError, BulkEvaluationSuccess]] = {
    val identity        = contextToIdentity(ctx)
    val hashedKey       = Crypto.sha256(apiKey)
    val effectiveLoader = loader.getOrElse(noopLoader)
    val hashAwareLoader = (_: String) => effectiveLoader(apiKey)
    flagCache.getOrLoadByApiKey(hashedKey, hashAwareLoader).flatMap {
      case Some(env) =>
        recordObservedKeys(env, ctx) >> recordTelemetry(env, telemetry) >> recordKeyUse(apiKey) >> recordRequest(
          env,
          isBulk = true,
        ) >> metrics.flagCacheHit >>
          env.flags.traverse { flag =>
            timed(Monad[F].pure(evaluateFlag(flag, identity, env.segments))).flatMap { case (result, duration) =>
              // For disabled flags, omit value to signal codeDefaultFlag per OFREP spec
              val jsonValOpt = result match {
                case EvalResult.Disabled => None
                case _ => Some(valueToJson(resultToValue(result).getOrElse(flag.defaultValue), flag.valueType))
              }
              val reason          = evalResultToReason(result)
              val variant         = resultToVariant(result)
              val metadata        = Some(Map("flagType" -> Json.fromString(flag.valueType.toString.toLowerCase)))
              val durationSeconds = duration.toNanos / 1e9
              metrics.flagEvaluationDuration(
                env.organizationId.toString,
                env.projectName,
                env.name,
                flag.key,
                durationSeconds,
              ) >>
                metrics
                  .flagEvaluationTotal(
                    env.organizationId.toString,
                    env.projectName,
                    env.name,
                    flag.key,
                    resultLabel(result),
                  )
                  .as(EvaluationResult.Success(EvaluationSuccess(flag.key, jsonValOpt, reason, variant, metadata)))
            }
          }
            .map(flags => Right(BulkEvaluationSuccess(flags, None)))
      case None =>
        metrics.flagCacheMiss.as(Left(OFREPError.Unauthorized))
    }
  }

  /** Get ETag for an environment */
  def getETag(apiKey: String): F[Option[String]] =
    flagCache.getETag(Crypto.sha256(apiKey))
}

/**
 * Regex matching that cannot take down flag evaluation: invalid patterns never match, and catastrophic backtracking is
 * aborted after a bounded number of character reads.
 */
private[flag] object SafeRegex {
  private val MaxCharReads = 1_000_000

  @SuppressWarnings(Array("org.wartremover.warts.Throw", "org.wartremover.warts.Var"))
  private final class BudgetedCharSequence(underlying: CharSequence) extends CharSequence {
    private var reads                                      = 0
    override def length(): Int                             = underlying.length()
    override def subSequence(s: Int, e: Int): CharSequence = new BudgetedCharSequence(underlying.subSequence(s, e))
    override def toString: String                          = underlying.toString
    override def charAt(i: Int): Char                      = {
      reads += 1
      if reads > MaxCharReads then throw new IllegalStateException("regex budget exceeded")
      underlying.charAt(i)
    }
  }

  def isValid(pattern: String): Boolean =
    try { java.util.regex.Pattern.compile(pattern); true }
    catch { case _: java.util.regex.PatternSyntaxException => false }

  def matches(pattern: String, input: String): Boolean =
    try java.util.regex.Pattern.compile(pattern).matcher(new BudgetedCharSequence(input)).matches()
    catch {
      case _: java.util.regex.PatternSyntaxException => false
      case _: IllegalStateException                  => false
    }
}
