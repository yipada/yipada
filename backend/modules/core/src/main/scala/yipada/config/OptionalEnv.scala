package yipada.config

import ciris.*

object OptionalEnv {

  /**
   * An optional environment variable, where blank counts as unset. Docker Compose passes `${SMTP_HOST:-}` on as an empty
   * string, which would otherwise look like a configured value.
   */
  def optionalEnv(name: String): ConfigValue[Effect, Option[String]] =
    nonBlank(env(name))

  private[config] def nonBlank(value: ConfigValue[Effect, String]): ConfigValue[Effect, Option[String]] =
    value.option.map(_.filterNot(_.isBlank))
}
