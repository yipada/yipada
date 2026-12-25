package yipada.admin.db.psql

import org.typelevel.doobie.Meta
import yipada.admin.auth.Action
import yipada.admin.db.{DestinationType, EventDeliveryStatus, EventOutboxStatus}
import yipada.admin.events.EventType
import yipada.admin.model.{AuthMethod, FlagKeyStyle, Theme}

trait DoobieOps extends yipada.db.DoobieOps {
  given authMethodMeta: Meta[AuthMethod] = Meta[String].imap { s =>
    s.toLowerCase match {
      case "password" => AuthMethod.Password
      case "oidc"     => AuthMethod.Oidc
      case _          => sys.error(s"Unknown AuthMethod: $s")
    }
  }(_.toString.toLowerCase)

  given themeMeta: Meta[Theme] = Meta[String].imap { s =>
    s.toLowerCase match {
      case "light" => Theme.Light
      case "dark"  => Theme.Dark
      case _       => sys.error(s"Unknown Theme: $s")
    }
  }(_.toString.toLowerCase)

  given actionMeta: Meta[Action] = Meta[String].imap { s =>
    Action
      .fromDbKey(s)
      .fold[Action](sys.error(s"Unknown action: $s"))(identity)
  }(Action.toDbKey)

  given flagKeyStyleMeta: Meta[FlagKeyStyle] = Meta[String].imap(FlagKeyStyle.valueOf)(_.toString)

  given eventDeliveryStatusMeta: Meta[EventDeliveryStatus] = Meta[String].imap { s =>
    EventDeliveryStatus
      .fromDbKey(s)
      .fold[EventDeliveryStatus](sys.error(s"Unknown EventDeliveryStatus: $s"))(identity)
  }(_.dbKey)

  given eventOutboxStatusMeta: Meta[EventOutboxStatus] = Meta[String].imap { s =>
    EventOutboxStatus
      .fromDbKey(s)
      .fold[EventOutboxStatus](sys.error(s"Unknown EventOutboxStatus: $s"))(identity)
  }(_.dbKey)

  given destinationTypeMeta: Meta[DestinationType] = Meta[String].imap { s =>
    DestinationType
      .fromDbKey(s)
      .fold[DestinationType](sys.error(s"Unknown DestinationType: $s"))(identity)
  }(_.dbKey)

  given eventTypeMeta: Meta[EventType] = Meta[String].imap { s =>
    EventType
      .fromDbKey(s)
      .fold[EventType](sys.error(s"Unknown EventType: $s"))(identity)
  }(_.dbKey)
}

object DoobieOps extends DoobieOps
