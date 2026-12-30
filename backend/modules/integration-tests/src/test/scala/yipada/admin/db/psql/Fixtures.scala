package yipada.admin.db.psql

import cats.data.NonEmptyList
import cats.syntax.option.*
import yipada.admin.model.*
import yipada.core.EncryptionService
import yipada.core.model.*
import yipada.test.TestSupport

//noinspection TypeAnnotation
trait Fixtures extends TestSupport {
  val testEncryptionService: EncryptionService =
    EncryptionService.fromKey("ZGV2LWVuY3J5cHRpb24ta2V5LWV4YWN0bHktMzJieSE=")

  val org1 = OrganizationData("Organization 1")
  val org2 = OrganizationData("Organization 2")

  val project1 = ProjectData("name", "#3B82F6", FlagKeyStyle.Kebab)
  val project2 = ProjectData("aname2", "#10B981", FlagKeyStyle.Kebab)

  val env1 = EnvironmentData("Development", None, "#22C55E", 0)
  val env2 = EnvironmentData("Production", "Production environment".some, "#EF4444", 0)

  val flag1 = FeatureFlagData(Key.applyUnsafe("key"), "name", "description".some, FlagValueType.String)
  val flag2 = FeatureFlagData(Key.applyUnsafe("key-2"), "name2", "description2".some, FlagValueType.String)

  val apiKey1 = ApiKeyData("zxcv", "zxcvasdfqwer", isPrimary = true, validUntil = None, lastUsedAt = None)
  val apiKey2 = ApiKeyData("rewq", "rewqfdsavcxz", isPrimary = true, validUntil = None, lastUsedAt = None)
  val apiKey3 = ApiKeyData("cdxe", "cdxewravqzsf", isPrimary = true, validUntil = None, lastUsedAt = None)
  val apiKey4 = ApiKeyData("cxav", "cxavwrefzdsq", isPrimary = true, validUntil = None, lastUsedAt = None)

  val flagRules1 = FlagRules(
    enabled = true,
    defaultValue = "default",
    matchRules = Seq(
      MatchRule(
        RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("country", "Sweden", MatchType.Equals))),
        "Is Swede",
      ),
      MatchRule(
        RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("language", "Swedish", MatchType.MatchesRegex))),
        "Speaks Swedish",
      ),
      MatchRule(
        RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("member", "club", MatchType.Contains))),
        "Is club member",
      ),
    ),
    variants = None,
  )

  val flagRules2 = FlagRules(
    enabled = true,
    defaultValue = "true",
    matchRules = Seq(
      MatchRule(
        RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("country-2", "Sweden 2", MatchType.Equals))),
        "Is Swede 2",
      ),
      MatchRule(
        RuleCondition.MatchConditions(
          NonEmptyList.one(MatchCondition("language-2", "Swedish 2", MatchType.MatchesRegex))
        ),
        "Speaks Swedish 2",
      ),
      MatchRule(
        RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("member-2", "club 2", MatchType.Contains))),
        "Is club 2 member",
      ),
    ),
    variants = None,
  )

  val flagRules3 = FlagRules(
    enabled = false,
    defaultValue = "false",
    matchRules = Seq.empty,
    variants = None,
  )

  val externalId = "test-external-id-12345"
  val user       = UserData(
    externalId = Some(externalId),
    authMethod = AuthMethod.Oidc,
    details =
      UserDetails(email = Email.fromStringUnsafe("user@example.com"), firstName = "firstName", lastName = "lastName"),
  )
}
