package yipada.config

import ciris.*
import com.comcast.ip4s.*

import scala.concurrent.duration.*

object ConfigDecoders {

  given portDecoder: ConfigDecoder[String, Port] =
    ConfigDecoder.lift(s => Port.fromString(s).toRight(ConfigError(s"Invalid port: $s")))

  given hostDecoder: ConfigDecoder[String, Host] =
    ConfigDecoder.lift(s => Host.fromString(s).toRight(ConfigError(s"Invalid host: $s")))

  given durationDecoder: ConfigDecoder[String, FiniteDuration] =
    ConfigDecoder.lift { s =>
      try
        Duration(s) match {
          case finite: FiniteDuration => Right(finite)
          case _                      => Left(ConfigError(s"Invalid finite duration: $s"))
        }
      catch case _: Exception => Left(ConfigError(s"Invalid duration: $s"))
    }
}
