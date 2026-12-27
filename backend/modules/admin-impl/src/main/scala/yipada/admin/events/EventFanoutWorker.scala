package yipada.admin.events

import cats.effect.std.UUIDGen
import cats.effect.{Clock, Temporal}
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import yipada.admin.db.{EventDeliveryRepo, EventDeliveryWrite, EventDestinationRepo, EventOutboxRepo, OutboxEvent}

import scala.concurrent.duration.*

class EventFanoutWorker[F[_]: Temporal: UUIDGen](
    outboxRepo: EventOutboxRepo[ConnectionIO],
    destinationRepo: EventDestinationRepo[ConnectionIO],
    deliveryRepo: EventDeliveryRepo[ConnectionIO],
    transact: ConnectionIO ~> F,
    retryDelay: FiniteDuration = 30.seconds,
)(using logger: Logger[F]) {

  def runOnce(batchSize: Int = 100): F[Int] =
    transact(outboxRepo.claimPendingFanout(batchSize)).flatMap { events =>
      events.traverse(processEvent).map(_.count(identity))
    }

  private def processEvent(event: OutboxEvent): F[Boolean] =
    (for {
      // Generate UUIDs in F before entering the ConnectionIO transaction
      destinations <- transact(
        destinationRepo.listSubscribed(event.orgId, event.projectId, event.environmentId, event.eventType)
      )
      deliveryIds <- destinations.traverse(_ => UUIDGen[F].randomUUID.map(_.toString))
      deliveries = destinations.zip(deliveryIds).map { case (destination, id) =>
        EventDeliveryWrite(
          deliveryId = id,
          eventOutboxId = event.id,
          eventId = event.eventId,
          destinationId = destination.id,
        )
      }
      // Compose enqueue + markFannedOut in a single transaction for atomicity
      _ <- transact {
        val enqueue =
          if deliveries.isEmpty then ().pure[ConnectionIO]
          else deliveryRepo.enqueueDeliveries(deliveries).void
        enqueue *> outboxRepo.markFannedOut(event.id)
      }
    } yield true).handleErrorWith { error =>
      for {
        now <- Clock[F].realTimeInstant
        _   <- transact(
          outboxRepo.markFanoutFailed(event.id, error.getMessage, now.plusMillis(retryDelay.toMillis))
        ).attempt.void
        _ <- logger.error(error)(s"Failed to fan out event ${event.eventId}")
      } yield false
    }
}
