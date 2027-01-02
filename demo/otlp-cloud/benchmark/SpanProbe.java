package bench;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizer;
import io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizerProvider;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.export.MemoryMode;
import io.opentelemetry.sdk.metrics.Aggregation;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.*;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.trace.*;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.*;
import java.util.Collection;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import java.nio.file.*;
import java.lang.management.*;
import java.util.concurrent.ForkJoinPool;

/** Test-only SDK SPI; delegates to the original processor and exporters, without replacing them. */
public final class SpanProbe implements AutoConfigurationCustomizerProvider {
    static volatile SpanProcessor processor;
    static final LongAdder started = new LongAdder(), ended = new LongAdder(), attempted = new LongAdder(),
            succeeded = new LongAdder(), failed = new LongAdder(), batches = new LongAdder(),
            exportNanos = new LongAdder();
    static final AtomicLong dropped = new AtomicLong(-1), processed = new AtomicLong(-1),
            queue = new AtomicLong(-1), queuePeak = new AtomicLong(-1), exportMax = new AtomicLong();
    static volatile boolean sawBsp, sawMetric;
    private static final AttributeKey<Boolean> DROP = AttributeKey.booleanKey("dropped");

    public void customize(AutoConfigurationCustomizer customizer) {
        if (!Boolean.getBoolean("diag.span")) return;
        customizer.addSpanProcessorCustomizer((delegate, config) -> {
            if (!(delegate instanceof BatchSpanProcessor)) return delegate;
            sawBsp = true;
            processor = delegate;
            return new SpanProcessor() {
                public boolean isStartRequired() { return true; }
                public void onStart(Context parent, ReadWriteSpan span) {
                    if (span.getSpanContext().isSampled()) started.increment();
                    if (delegate.isStartRequired()) delegate.onStart(parent, span);
                }
                public boolean isEndRequired() { return true; }
                public void onEnd(ReadableSpan span) {
                    if (span.getSpanContext().isSampled()) ended.increment();
                    if (delegate.isEndRequired()) delegate.onEnd(span);
                }
                public CompletableResultCode forceFlush() { return delegate.forceFlush(); }
                public CompletableResultCode shutdown() { return delegate.shutdown(); }
            };
        });
        customizer.addSpanExporterCustomizer((delegate, config) -> new SpanExporter() {
            public CompletableResultCode export(Collection<SpanData> spans) {
                int n = spans.size();
                attempted.add(n);
                batches.increment();
                long start = System.nanoTime();
                try {
                    CompletableResultCode result = delegate.export(spans);
                    result.whenComplete(() -> {
                        long duration = System.nanoTime() - start;
                        exportNanos.add(duration);
                        exportMax.accumulateAndGet(duration, Math::max);
                        if (result.isSuccess()) succeeded.add(n); else failed.add(n);
                    });
                    return result;
                } catch (RuntimeException | Error ex) {
                    failed.add(n); throw ex;
                }
            }
            public CompletableResultCode flush() { return delegate.flush(); }
            public CompletableResultCode shutdown() { return delegate.shutdown(); }
        });
        customizer.addMetricExporterCustomizer((delegate, config) -> new MetricExporter() {
            public CompletableResultCode export(Collection<MetricData> metrics) {
                for (MetricData metric : metrics) {
                    if (!"io.opentelemetry.sdk.trace".equals(metric.getInstrumentationScopeInfo().getName())) continue;
                    if ("queueSize".equals(metric.getName()) && metric.getType() == MetricDataType.LONG_GAUGE) {
                        for (LongPointData point : metric.getLongGaugeData().getPoints()) {
                            queue.set(point.getValue());
                            queuePeak.accumulateAndGet(point.getValue(), Math::max);
                            sawMetric = true;
                        }
                    } else if ("processedSpans".equals(metric.getName()) && metric.getType() == MetricDataType.LONG_SUM) {
                        boolean delta = metric.getLongSumData().getAggregationTemporality() == AggregationTemporality.DELTA;
                        for (LongPointData point : metric.getLongSumData().getPoints()) {
                            Boolean drop = point.getAttributes().get(DROP);
                            if (drop == null) continue;
                            AtomicLong target = drop ? dropped : processed;
                            if (delta) target.updateAndGet(v -> Math.max(0, v) + point.getValue());
                            else target.set(point.getValue());
                        }
                    }
                }
                return delegate.export(metrics);
            }
            public AggregationTemporality getAggregationTemporality(InstrumentType type) { return delegate.getAggregationTemporality(type); }
            public Aggregation getDefaultAggregation(InstrumentType type) { return delegate.getDefaultAggregation(type); }
            public MemoryMode getMemoryMode() { return delegate.getMemoryMode(); }
            public CompletableResultCode flush() { return delegate.flush(); }
            public CompletableResultCode shutdown() { return delegate.shutdown(); }
        });
    }

    static void report(String tag, boolean flush) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        System.err.printf(java.util.Locale.ROOT,
            "DIAG {\"tag\":\"%s\",\"epoch_ms\":%d,\"processors\":%d,\"common_parallelism\":%d,\"threads_started\":%d,\"threads_live\":%d,\"threads_peak\":%d,\"heap_used\":%d,\"bsp\":%s,\"sdk_metric\":%s,\"started\":%d,\"ended\":%d,\"attempted\":%d,\"succeeded\":%d,\"failed\":%d,\"batches\":%d,\"export_nanos\":%d,\"export_max_nanos\":%d,\"queue\":%d,\"queue_peak\":%d,\"dropped\":%d,\"processed\":%d,\"flush_success\":%s}%n",
            tag,System.currentTimeMillis(),Runtime.getRuntime().availableProcessors(),ForkJoinPool.getCommonPoolParallelism(),
            threads.getTotalStartedThreadCount(),threads.getThreadCount(),threads.getPeakThreadCount(),
            ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(),sawBsp,sawMetric,started.sum(),ended.sum(),
            attempted.sum(),succeeded.sum(),failed.sum(),batches.sum(),exportNanos.sum(),exportMax.get(),queue.get(),queuePeak.get(),
            dropped.get(),processed.get(),flush);
        System.err.flush();
    }

    static void start() {
        Thread t = new Thread(() -> {
            Path control = Paths.get(System.getProperty("diag.control"));
            long next = 0;
            while (true) {
                try {
                    if (Files.exists(control)) {
                        String tag = new String(Files.readAllBytes(control), java.nio.charset.StandardCharsets.UTF_8).trim();
                        Files.delete(control);
                        boolean flush = processor == null || processor.forceFlush().join(30, TimeUnit.SECONDS).isSuccess();
                        // allow at least two existing metric-export intervals to observe cumulative drops
                        Thread.sleep(2300);
                        report(tag, flush);
                    }
                    long now = System.currentTimeMillis();
                    if (now >= next) { report("sample", false); next = now + 1000; }
                    Thread.sleep(100);
                } catch (InterruptedException stop) { return; }
                catch (Exception ex) { ex.printStackTrace(); }
            }
        }, "diagnostic-sampler");
        t.setDaemon(true);
        t.start();
    }
}
