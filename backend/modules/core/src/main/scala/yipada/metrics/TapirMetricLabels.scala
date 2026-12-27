package yipada.metrics

import sttp.tapir.server.metrics.MetricLabels

object TapirMetricLabels {
  val defaultWithStatusCode: MetricLabels =
    MetricLabels(
      forRequest = MetricLabels.Default.forRequest,
      forEndpoint = MetricLabels.Default.forEndpoint,
      forResponse = MetricLabels.Default.forResponse ++ List(
        "status_code" -> {
          case Right(response) => Some(response.code.code.toString)
          case Left(_)         => Some("500")
        }
      ),
    )
}
