package yipada.admin.auth

import io.circe.parser.decode
import io.circe.syntax.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.{EitherValues, OptionValues}

class ActionTest extends AnyFlatSpec with Matchers with EitherValues with OptionValues {

  // ==================== Action.toDbKey tests ====================

  "Action.toDbKey" should "convert Org actions" in {
    Action.toDbKey(Action.Org.Read) shouldBe "org:read"
    Action.toDbKey(Action.Org.Manage) shouldBe "org:manage"
    Action.toDbKey(Action.Org.MemberManage) shouldBe "org:member_manage"
    Action.toDbKey(Action.Org.ProjectCreate) shouldBe "org:project_create"
  }

  it should "convert Project actions" in {
    Action.toDbKey(Action.Project.Read) shouldBe "project:read"
    Action.toDbKey(Action.Project.Manage) shouldBe "project:manage"
    Action.toDbKey(Action.Project.SegmentManage) shouldBe "project:segment_manage"
    Action.toDbKey(Action.Project.FlagManage) shouldBe "project:flag_manage"
    Action.toDbKey(Action.Project.AuditLogRead) shouldBe "project:audit_log_read"
    Action.toDbKey(Action.Project.EnvCreate) shouldBe "project:env_create"
  }

  it should "convert Env actions" in {
    Action.toDbKey(Action.Env.Manage) shouldBe "env:manage"
    Action.toDbKey(Action.Env.FlagRuleManage) shouldBe "env:flag_rule_manage"
    Action.toDbKey(Action.Env.ApiKeyManage) shouldBe "env:api_key_manage"
  }

  // ==================== Action.fromDbKey tests ====================

  "Action.fromDbKey" should "parse all Org action keys" in {
    Action.fromDbKey("org:read").value shouldBe Action.Org.Read
    Action.fromDbKey("org:manage").value shouldBe Action.Org.Manage
    Action.fromDbKey("org:member_manage").value shouldBe Action.Org.MemberManage
    Action.fromDbKey("org:project_create").value shouldBe Action.Org.ProjectCreate
  }

  it should "parse all Project action keys" in {
    Action.fromDbKey("project:read").value shouldBe Action.Project.Read
    Action.fromDbKey("project:manage").value shouldBe Action.Project.Manage
    Action.fromDbKey("project:segment_manage").value shouldBe Action.Project.SegmentManage
    Action.fromDbKey("project:flag_manage").value shouldBe Action.Project.FlagManage
    Action.fromDbKey("project:audit_log_read").value shouldBe Action.Project.AuditLogRead
    Action.fromDbKey("project:env_create").value shouldBe Action.Project.EnvCreate
  }

  it should "parse all Env action keys" in {
    Action.fromDbKey("env:manage").value shouldBe Action.Env.Manage
    Action.fromDbKey("env:flag_rule_manage").value shouldBe Action.Env.FlagRuleManage
    Action.fromDbKey("env:api_key_manage").value shouldBe Action.Env.ApiKeyManage
  }

  it should "return None for unknown keys" in {
    Action.fromDbKey("unknown:action") shouldBe None
    Action.fromDbKey("org:unknown") shouldBe None
    Action.fromDbKey("") shouldBe None
  }

  // ==================== Action.all tests ====================

  it should "contain all Org actions" in {
    Action.all should contain allElementsOf Action.Org.values
  }

  it should "contain all Project actions" in {
    Action.all should contain allElementsOf Action.Project.values
  }

  it should "contain all Env actions" in {
    Action.all should contain allElementsOf Action.Env.values
  }

  // ==================== Action round-trip tests ====================

  "Action toDbKey/fromDbKey" should "round-trip all actions" in
    Action.all.foreach { action =>
      val key    = Action.toDbKey(action)
      val parsed = Action.fromDbKey(key)
      parsed.value shouldBe action
    }

  // ==================== Action JSON codec tests ====================

  "Action JSON codec" should "encode actions to JSON strings" in {
    (Action.Org.Read: Action).asJson.noSpaces shouldBe "\"org:read\""
    (Action.Project.FlagManage: Action).asJson.noSpaces shouldBe "\"project:flag_manage\""
    (Action.Env.ApiKeyManage: Action).asJson.noSpaces shouldBe "\"env:api_key_manage\""
  }

  it should "decode valid JSON strings to actions" in {
    decode[Action]("\"org:read\"").value shouldBe Action.Org.Read
    decode[Action]("\"project:flag_manage\"").value shouldBe Action.Project.FlagManage
    decode[Action]("\"env:api_key_manage\"").value shouldBe Action.Env.ApiKeyManage
  }

  it should "fail decoding for unknown action strings" in {
    decode[Action]("\"unknown:action\"").isLeft shouldBe true
  }

  it should "round-trip all actions through JSON" in
    Action.all.foreach { action =>
      val json    = action.asJson
      val decoded = json.as[Action]
      decoded.value shouldBe action
    }
}
