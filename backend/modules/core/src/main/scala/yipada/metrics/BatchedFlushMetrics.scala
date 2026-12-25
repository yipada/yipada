package yipada.metrics

import cats.Applicative
import cats.syntax.applicative.*
import io.prometheus.metrics.core.metrics.{Counter, Histogram}
import io.prometheus.metrics.model.registry.PrometheusRegistry

trait BatchedFlushMetrics[F[_]] {
  def observeSectionFlush(section: String, entries: Int, durationSeconds: Double): F[Unit]
  def observeCycleFlush(totalEntries: Int, durationSeconds: Double): F[Unit]
  def incrementSectionFailure(section: String): F[Unit]
}

object BatchedFlushMetrics {
  def noop[F[_]: Applicative]: BatchedFlushMetrics[F] = new BatchedFlushMetrics[F] {
    override def observeSectionFlush(section: String, entries: Int, durationSeconds: Double): F[Unit] =
      ().pure[F]

    override def observeCycleFlush(totalEntries: Int, durationSeconds: Double): F[Unit] =
      ().pure[F]

    override def incrementSectionFailure(section: String): F[Unit] =
      ().pure[F]
  }
}

class PrometheusBatchedFlushMetrics[F[_]: Applicative](registry: PrometheusRegistry) extends BatchedFlushMetrics[F] {
  private val sectionFlushDuration: Histogram = Histogram
    .builder()
    .name("batched_metrics_flush_section_duration_seconds")
    .help("Duration of batched metrics flush per section")
    .labelNames("section")
    .register(registry)

  private val sectionFlushEntries: Histogram = Histogram
    .builder()
    .name("batched_metrics_flush_section_entries")
    .help("Number of entries flushed per batched metrics section")
    .labelNames("section")
    .register(registry)

  private val sectionFlushFailuresTotal: Counter = Counter
    .builder()
    .name("batched_metrics_flush_section_failures_total")
    .help("Total number of batched metrics flush failures per section")
    .labelNames("section")
    .register(registry)

  private val cycleFlushDuration: Histogram = Histogram
    .builder()
    .name("batched_metrics_flush_cycle_duration_seconds")
    .help("Duration of full batched metrics flush cycle")
    .register(registry)

  private val cycleFlushEntries: Histogram = Histogram
    .builder()
    .name("batched_metrics_flush_cycle_entries")
    .help("Total number of entries flushed per full batched metrics flush cycle")
    .register(registry)

  private val cycleFlushesTotal: Counter = Counter
    .builder()
    .name("batched_metrics_flush_cycles_total")
    .help("Total number of batched metrics flush cycles")
    .register(registry)

  override def observeSectionFlush(section: String, entries: Int, durationSeconds: Double): F[Unit] = {
    sectionFlushDuration.labelValues(section).observe(durationSeconds)
    sectionFlushEntries.labelValues(section).observe(entries.toDouble)
    ().pure[F]
  }

  override def observeCycleFlush(totalEntries: Int, durationSeconds: Double): F[Unit] = {
    cycleFlushDuration.observe(durationSeconds)
    cycleFlushEntries.observe(totalEntries.toDouble)
    cycleFlushesTotal.inc()
    ().pure[F]
  }

  override def incrementSectionFailure(section: String): F[Unit] = {
    sectionFlushFailuresTotal.labelValues(section).inc()
    ().pure[F]
  }
}

object PrometheusBatchedFlushMetrics {
  def apply[F[_]: Applicative](registry: PrometheusRegistry): PrometheusBatchedFlushMetrics[F] =
    new PrometheusBatchedFlushMetrics[F](registry)
}
