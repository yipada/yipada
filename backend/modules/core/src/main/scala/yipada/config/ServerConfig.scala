package yipada.config

import ciris.*
import com.comcast.ip4s.*
import yipada.config.ConfigDecoders.given

case class ServerConfig(
    host: Host,
    port: Port,
    enableDocs: Boolean,
    metricsHost: Host,
    metricsPort: Port,
)

object ServerConfig {

  def fromEnv(defaultPort: Port): ConfigValue[Effect, ServerConfig] =
    for {
      host        <- env("BIND_HOST").as[Host].default(host"0.0.0.0")
      port        <- env("BIND_PORT").as[Port].default(defaultPort)
      enableDocs  <- env("ENABLE_DOCS").as[Boolean].default(true)
      metricsHost <- env("METRICS_BIND_HOST").as[Host].default(host)
      metricsPort <- env("METRICS_BIND_PORT").as[Port].default(port"9090")
    } yield ServerConfig(host, port, enableDocs, metricsHost, metricsPort)
}
