package yipada.admin.events

import yipada.admin.db.DeliveryTask

sealed trait DeliveryResult {
  def statusCode: Option[Int]
  def message: String
}

case class DeliverySuccess(status: Int) extends DeliveryResult {
  override def statusCode: Option[Int] = Some(status)
  override def message: String         = "Delivery succeeded"
}

case class DeliveryRetryableFailure(statusCode: Option[Int], message: String) extends DeliveryResult

case class DeliveryPermanentFailure(statusCode: Option[Int], message: String) extends DeliveryResult

trait EventDeliverySender[F[_]] {
  def send(task: DeliveryTask): F[DeliveryResult]
}
