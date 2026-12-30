package yipada.admin.db.psql

import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*
import yipada.admin.model.{AuthMethod, UserDetails}
import yipada.core.model.Email

//noinspection TypeAnnotation
class UserRepoPsqlTest extends RepoTest {
  val repo = UserRepoPsql()

  // OIDC user tests

  it should "upsert a user from OIDC" in
    repo
      .upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      .transact(transactor)
      .asserting { result =>
        result shouldBe userId(1)
      }

  it should "update existing user on upsert" in {
    val updatedEmail = Email.fromStringUnsafe("updated@email.com")

    val test = for {
      id1 <- repo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      id2 <- repo.upsertFromOidc(externalId, updatedEmail, "newFirst", "newLast")
      u   <- repo.getById(id1)
    } yield (id1, id2, u)

    test.transact(transactor).asserting { (id1, id2, u) =>
      id1 shouldBe id2
      u.value.data.details.email shouldBe updatedEmail
      u.value.data.authMethod shouldBe AuthMethod.Oidc
    }
  }

  it should "update user details" in {
    val updated =
      UserDetails(
        email = Email.fromStringUnsafe("email2@example.com"),
        firstName = "firstName2",
        lastName = "lastName2",
      )

    val test = for {
      id   <- repo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      _    <- repo.updateDetails(id, updated)
      user <- repo.getById(id)
    } yield user

    test.transact(transactor).asserting { user =>
      user.value.data.details shouldBe updated
    }
  }

  it should "find user by email" in {
    val test = for {
      id    <- repo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      user1 <- repo.findByEmail(user.details.email)
      user2 <- repo.findByEmail(Email.fromStringUnsafe("unknown@example.com"))
    } yield (id, user1, user2)

    test.transact(transactor).asserting { (id, user1, user2) =>
      user1.value.id shouldBe id
      user2 shouldBe empty
    }
  }

  it should "find user by external ID" in {
    val test = for {
      id    <- repo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      user1 <- repo.findByExternalId(externalId)
      user2 <- repo.findByExternalId("unknown-external-id")
    } yield (id, user1, user2)

    test.transact(transactor).asserting { (id, user1, user2) =>
      user1.value.id shouldBe id
      user2 shouldBe empty
    }
  }

  // Password user tests

  it should "create a password user" in {
    val test = for {
      result <- repo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hashedpassword123", "Test", "User")
      user   <- repo.getById(result.value)
    } yield (result, user)

    test.transact(transactor).asserting { (result, user) =>
      result.isRight shouldBe true
      user.value.data.authMethod shouldBe AuthMethod.Password
      user.value.data.externalId shouldBe None
      user.value.data.details.email.value shouldBe "test@example.com"
    }
  }

  it should "reject duplicate email for password users" in {
    val test = for {
      result1 <- repo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash1", "Test", "User")
      result2 <- repo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash2", "Test2", "User2")
    } yield (result1, result2)

    test.transact(transactor).asserting { (result1, result2) =>
      result1.isRight shouldBe true
      result2.isLeft shouldBe true
    }
  }

  it should "get and set password hash" in {
    val test = for {
      userId <- repo
        .createPasswordUser(Email.fromStringUnsafe("test@example.com"), "originalhash", "Test", "User")
        .orError
      hash1   <- repo.getPasswordHash(userId)
      updated <- repo.setPasswordHash(userId, "newhash")
      hash2   <- repo.getPasswordHash(userId)
    } yield (hash1, updated, hash2)

    test.transact(transactor).asserting { (hash1, updated, hash2) =>
      hash1.value shouldBe "originalhash"
      updated shouldBe true
      hash2.value shouldBe "newhash"
    }
  }

  it should "not get password hash for OIDC users" in {
    val test = for {
      userId <- repo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      hash   <- repo.getPasswordHash(userId)
    } yield hash

    test.transact(transactor).asserting { hash =>
      hash shouldBe empty
    }
  }

  it should "set a password and switch an OIDC user to password auth" in {
    val test = for {
      id      <- repo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      before  <- repo.getPasswordHash(id)
      updated <- repo.setPasswordAndEnable(id, "freshhash")
      after   <- repo.getPasswordHash(id)
      u       <- repo.getById(id)
    } yield (before, updated, after, u)

    test.transact(transactor).asserting { (before, updated, after, u) =>
      before shouldBe empty
      updated shouldBe true
      after.value shouldBe "freshhash"
      u.value.data.authMethod shouldBe AuthMethod.Password
    }
  }

  it should "rotate the hash for an existing password user via setPasswordAndEnable" in {
    val test = for {
      id <- repo.createPasswordUser(Email.fromStringUnsafe("pw@example.com"), "originalhash", "Test", "User").orError
      updated <- repo.setPasswordAndEnable(id, "rotatedhash")
      hash    <- repo.getPasswordHash(id)
      u       <- repo.getById(id)
    } yield (updated, hash, u)

    test.transact(transactor).asserting { (updated, hash, u) =>
      updated shouldBe true
      hash.value shouldBe "rotatedhash"
      u.value.data.authMethod shouldBe AuthMethod.Password
    }
  }

  it should "return false from setPasswordAndEnable for a missing user" in
    repo
      .setPasswordAndEnable(userId(999999), "hash")
      .transact(transactor)
      .asserting(_ shouldBe false)

  // F-003: emails are normalized on write and looked up case-consistently.

  it should "store emails normalized and look them up regardless of input case" in {
    val test = for {
      created <- repo
        .createPasswordUser(Email.fromStringUnsafe("Mixed.Case@Example.COM"), "hash", "Mixed", "Case")
        .orError
      stored <- repo.getById(created)
      found  <- repo.findByEmail(Email.fromStringUnsafe("MIXED.CASE@EXAMPLE.COM"))
    } yield (created, stored, found)

    test.transact(transactor).asserting { (created, stored, found) =>
      stored.value.data.details.email.value shouldBe "mixed.case@example.com"
      found.map(_.id) shouldBe Some(created)
    }
  }

  it should "reject a non-normalized email at the database level (V048 CHECK)" in {
    val rawInsert =
      sql"""INSERT INTO users (auth_method, email, password_hash, first_name, last_name, created_at, updated_at)
           |VALUES ('password', 'NotNormalized@Example.COM', 'hash', 'First', 'Last', NOW(), NOW())
         """.stripMargin.update.run

    rawInsert.attemptSql.transact(transactor).asserting { result =>
      result shouldBe a[Left[?, ?]]
    }
  }

  it should "reject a malformed email at the database level (V048 CHECK)" in {
    val rawInsert =
      sql"""INSERT INTO users (auth_method, email, password_hash, first_name, last_name, created_at, updated_at)
           |VALUES ('password', 'notanemail', 'hash', 'First', 'Last', NOW(), NOW())
         """.stripMargin.update.run

    rawInsert.attemptSql.transact(transactor).asserting { result =>
      result shouldBe a[Left[?, ?]]
    }
  }

  it should "list all users" in {
    val test = for {
      _     <- repo.upsertFromOidc(externalId, Email.fromStringUnsafe("oidc@example.com"), "OIDC", "User")
      _     <- repo.createPasswordUser(Email.fromStringUnsafe("password@example.com"), "hash", "Password", "User")
      users <- repo.list
    } yield users

    test.transact(transactor).asserting { users =>
      users should have size 2
      users.map(_.data.authMethod).toSet shouldBe Set(AuthMethod.Oidc, AuthMethod.Password)
    }
  }

  it should "delete a user" in {
    val test = for {
      userId  <- repo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      before  <- repo.getById(userId)
      deleted <- repo.delete(userId)
      after   <- repo.getById(userId)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe true
      after shouldBe empty
    }
  }
}
