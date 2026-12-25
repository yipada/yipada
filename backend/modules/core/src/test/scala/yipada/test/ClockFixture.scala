package yipada.test

import cats.Applicative
import cats.effect.*
import cats.implicits.*

import java.time.{Duration as JDuration, Instant}
import scala.concurrent.duration.{Duration, FiniteDuration}

trait ClockFixture {
  implicit def constantClock[F[_]: Applicative]: Clock[F] =
    clockAt(ClockFixture.arbitraryInstant)

  def clockAt[F[_]: Applicative](time: Instant): Clock[F] =
    ClockFixture.constant(time)

  def variableClock[F[_]: Applicative](timeRef: Ref[F, Instant]): Clock[F] =
    ClockFixture.variable(timeRef)
}

object ClockFixture {
  val arbitraryInstant: Instant = Instant.ofEpochMilli(425044800000L)

  private implicit class InstantOps(i: Instant) {
    def durationFromEpoch: FiniteDuration = Duration.fromNanos(JDuration.between(Instant.EPOCH, i).toNanos)
  }

  def constant[F[_]: Applicative](time: Instant): Clock[F] =
    new Clock[F] {
      override def applicative = Applicative[F]
      override def monotonic   = applicative.pure(time.durationFromEpoch)
      override def realTime    = monotonic
    }

  def variable[F[_]: Applicative](timeRef: Ref[F, Instant]): Clock[F] =
    new Clock[F] {
      override def applicative = Applicative[F]
      override def monotonic   = timeRef.get.map(_.durationFromEpoch)
      override def realTime    = monotonic
    }
}
