package yipada.admin

import cats.effect.IO
import cats.~>
import org.typelevel.doobie.ConnectionIO

trait DbSupport {
  // Test transactor
  val testTransact: ConnectionIO ~> IO = new (ConnectionIO ~> IO) {
    override def apply[A](fa: ConnectionIO[A]): IO[A] = {
      import cats.Id as CatsId
      import org.typelevel.doobie.free.connection.ConnectionOp
      val interpreter: ConnectionOp ~> CatsId = new (ConnectionOp ~> CatsId) {
        override def apply[B](op: ConnectionOp[B]): CatsId[B] =
          throw new RuntimeException(s"Unexpected ConnectionOp in unit test: $op")
      }
      IO.delay(fa.foldMap(interpreter))
    }
  }

}
