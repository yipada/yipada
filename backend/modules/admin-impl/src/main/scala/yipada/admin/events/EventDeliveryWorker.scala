package yipada.admin.events

import cats.effect.implicits.*
import cats.effect.std.{Random, Semaphore}
import cats.effect.{Clock, Temporal}
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import yipada.admin.db.{DeliveryAttemptWrite, DeliveryTask, EventDeliveryRepo}

import java.time.Instant
import scala.concurrent.duration.*

class EventDeliveryWorker[F[_]: Temporal: Random](
    deliveryRepo: EventDeliveryRepo[ConnectionIO],
    sender: EventDeliverySender[F],
    transact: ConnectionIO ~> F,
    maxParallelism: Int = 8,
)(using logger: Logger[F]) {

  private val maxBackoff: FiniteDuration  = 15.minutes
  private val baseBackoff: FiniteDuration = 5.seconds

  def runOnce(batchSize: Int = 100, workerId: String = "event-delivery-worker", leaseSeconds: Int = 60): F[Int] =
    transact(deliveryRepo.claimDueDeliveries(batchSize, workerId, leaseSeconds = leaseSeconds)).flatMap { tasks =>
      processTasks(tasks).map(_.count(identity))
    }

  private def processTasks(tasks: List[DeliveryTask]): F[List[Boolean]] = {
    val parallelism = math.max(1, maxParallelism)
    if parallelism == 1 then tasks.traverse(processTask)
    else
      Semaphore[F](parallelism.toLong).flatMap { semaphore =>
        tasks.parTraverse { task =>
          semaphore.permit.use(_ => processTask(task))
        }
      }
  }

  private def processTask(task: DeliveryTask): F[Boolean] =
    for {
      startedAt     <- Clock[F].realTimeInstant
      resultOrError <- sender.send(task).attempt
      finishedAt    <- Clock[F].realTimeInstant
      durationMs = math.min(java.time.Duration.between(startedAt, finishedAt).toMillis, Int.MaxValue.toLong).toInt
      processed <- resultOrError match {
        case Right(result) => handleResult(task, result, startedAt, finishedAt, durationMs)
        case Left(error)   =>
          val result = DeliveryRetryableFailure(None, Option(error.getMessage).getOrElse(error.getClass.getSimpleName))
          logger.error(error)(s"Delivery transport failed for delivery ${task.deliveryId}") *>
            handleResult(task, result, startedAt, finishedAt, durationMs)
      }
    } yield processed

  private def handleResult(
      task: DeliveryTask,
      result: DeliveryResult,
      startedAt: Instant,
      finishedAt: Instant,
      durationMs: Int,
  ): F[Boolean] = {
    val attemptWrite = DeliveryAttemptWrite(
      deliveryId = task.id,
      attemptNo = task.attemptCount,
      startedAt = startedAt,
      finishedAt = finishedAt,
      durationMs = durationMs,
      requestHeadersJson = None,
      requestBodySha256 = None,
      responseStatus = result.statusCode,
      responseHeadersJson = None,
      errorClass = result match {
        case _: DeliverySuccess          => None
        case _: DeliveryRetryableFailure => Some("retryable")
        case _: DeliveryPermanentFailure => Some("permanent")
      },
      errorMessage = result match {
        case _: DeliverySuccess => None
        case other              => Some(other.message)
      },
    )

    result match {
      case success: DeliverySuccess =>
        transact(deliveryRepo.addAttempt(attemptWrite) *> deliveryRepo.markSucceeded(task.id, success.status)).as(true)

      case retryable: DeliveryRetryableFailure =>
        val exceeded = task.attemptCount >= task.maxAttempts
        if exceeded then
          transact(
            deliveryRepo
              .addAttempt(attemptWrite) *> deliveryRepo.markDeadLetter(task.id, retryable.statusCode, retryable.message)
          ) *> maybeAutoDisableDestination(task, retryable.statusCode, isPermanentFailure = false).as(false)
        else
          for {
            nextAttemptAt <- nextRetryAt(task.attemptCount)
            _             <- transact(
              deliveryRepo.addAttempt(attemptWrite) *>
                deliveryRepo.scheduleRetry(task.id, nextAttemptAt, retryable.statusCode, retryable.message)
            )
          } yield false

      case permanent: DeliveryPermanentFailure =>
        transact(
          deliveryRepo.addAttempt(attemptWrite) *> deliveryRepo.markPermanentFailure(
            task.id,
            permanent.statusCode,
            permanent.message,
          )
        ) *> maybeAutoDisableDestination(task, permanent.statusCode, isPermanentFailure = true).as(false)
    }
  }

  private def maybeAutoDisableDestination(
      task: DeliveryTask,
      statusCode: Option[Int],
      isPermanentFailure: Boolean,
  ): F[Unit] =
    transact(
      deliveryRepo.autoDisableDestinationIfNeeded(task.destinationId, statusCode, isPermanentFailure)
    ).flatMap {
      case Some(reason) =>
        logger.warn(
          s"Auto-disabled destination ${task.destinationId} for delivery ${task.deliveryId} (reason=$reason)"
        )
      case None =>
        Temporal[F].unit
    }

  private def nextRetryAt(attemptCount: Int): F[Instant] = {
    val exp               = math.max(0, attemptCount - 1)
    val backoffMillisLong = math.min(baseBackoff.toMillis * math.pow(2d, exp.toDouble).toLong, maxBackoff.toMillis)
    val jitterBound       = math.max(1L, backoffMillisLong / 4)
    for {
      now    <- Clock[F].realTimeInstant
      jitter <- Random[F].betweenLong(0L, jitterBound)
    } yield now.plusMillis(backoffMillisLong + jitter)
  }
}
