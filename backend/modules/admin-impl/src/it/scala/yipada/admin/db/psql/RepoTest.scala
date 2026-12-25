package yipada.admin.db.psql

import cats.effect.testing.scalatest.AsyncIOSpec
import yipada.test.DbTestSuite
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.{EitherValues, OptionValues}

trait RepoTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with DbTestSuite
    with Matchers
    with OptionValues
    with EitherValues
    with Fixtures
