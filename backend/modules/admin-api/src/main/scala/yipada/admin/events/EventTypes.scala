package yipada.admin.events

import io.circe.{Decoder, Encoder}
import sttp.tapir.{Schema, Validator}

enum EventType(val dbKey: String) {
  case FlagCreated        extends EventType("flag.created")
  case FlagUpdated        extends EventType("flag.updated")
  case FlagDeleted        extends EventType("flag.deleted")
  case FlagRulesCreated   extends EventType("flag.rules.created")
  case FlagRulesUpdated   extends EventType("flag.rules.updated")
  case EnvironmentCreated extends EventType("environment.created")
  case EnvironmentUpdated extends EventType("environment.updated")
  case EnvironmentDeleted extends EventType("environment.deleted")
  case SegmentCreated     extends EventType("segment.created")
  case SegmentUpdated     extends EventType("segment.updated")
  case SegmentDeleted     extends EventType("segment.deleted")
  case ApiKeyRotated      extends EventType("apikey.rotated")
  case ProjectUpdated     extends EventType("project.updated")
}

object EventType {
  private val byDbKey: Map[String, EventType] =
    EventType.values.iterator.map(eventType => eventType.dbKey -> eventType).toMap

  def fromDbKey(value: String): Option[EventType] = byDbKey.get(value)

  given Encoder[EventType] = Encoder.encodeString.contramap(_.dbKey)
  given Decoder[EventType] = Decoder.decodeString.emap { value =>
    fromDbKey(value).toRight(s"Invalid event type: $value")
  }
  given Schema[EventType] =
    Schema.string
      .validate(Validator.enumeration(EventType.values.toList, (eventType: EventType) => Some(eventType.dbKey)))
}

object EventTypes {
  val FlagCreated: EventType        = EventType.FlagCreated
  val FlagUpdated: EventType        = EventType.FlagUpdated
  val FlagDeleted: EventType        = EventType.FlagDeleted
  val FlagRulesCreated: EventType   = EventType.FlagRulesCreated
  val FlagRulesUpdated: EventType   = EventType.FlagRulesUpdated
  val EnvironmentCreated: EventType = EventType.EnvironmentCreated
  val EnvironmentUpdated: EventType = EventType.EnvironmentUpdated
  val EnvironmentDeleted: EventType = EventType.EnvironmentDeleted
  val SegmentCreated: EventType     = EventType.SegmentCreated
  val SegmentUpdated: EventType     = EventType.SegmentUpdated
  val SegmentDeleted: EventType     = EventType.SegmentDeleted
  val ApiKeyRotated: EventType      = EventType.ApiKeyRotated
  val ProjectUpdated: EventType     = EventType.ProjectUpdated

  val all: List[EventType] = EventType.values.toList
}
