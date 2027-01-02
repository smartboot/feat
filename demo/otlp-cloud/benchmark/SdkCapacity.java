package bench;

import io.opentelemetry.api.trace.*;
import io.opentelemetry.context.Context;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.*;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

public class SdkCapacity {
    static final class CountingExporter implements SpanExporter {
        final SpanExporter delegate;
        final AtomicLong attempted = new AtomicLong(), succeeded = new AtomicLong(), failed = new AtomicLong();
        final AtomicLong batches = new AtomicLong();
        CountingExporter(SpanExporter delegate) { this.delegate = delegate; }
        public CompletableResultCode export(Collection<SpanData> spans) {
            int n = spans.size();
            attempted.addAndGet(n);
            batches.incrementAndGet();
            CompletableResultCode result = delegate.export(spans);
            result.whenComplete(() -> {
                if (result.isSuccess()) succeeded.addAndGet(n);
                else failed.addAndGet(n);
            });
            return result;
        }
        public CompletableResultCode flush() { return delegate.flush(); }
        public CompletableResultCode shutdown() { return delegate.shutdown(); }
        long[] snapshot() { return new long[]{attempted.get(), succeeded.get(), failed.get(), batches.get()}; }
    }

    static void span(Tracer tracer) {
        tracer.spanBuilder("GET /probe").setNoParent().setSpanKind(SpanKind.SERVER)
            .setAttribute("http.request.method", "GET").setAttribute("http.route", "/probe")
            .setAttribute("url.scheme", "http").setAttribute("url.path", "/probe")
            .setAttribute("network.protocol.version", "1.1")
            .setAttribute("http.response.status_code", 200L).startSpan().end();
    }

    // Fixed offered rate, split across two producers. Report actual completed count
    // because GC and CPU contention may prevent the target from being achieved.
    static long generate(Tracer tracer, int rate, int seconds) throws InterruptedException {
        final long start = System.nanoTime() + 100_000_000L, end = start + seconds * 1_000_000_000L;
        final long[] counts = new long[2];
        Thread[] threads = new Thread[2];
        for (int i = 0; i < threads.length; i++) {
            final int idx = i;
            threads[i] = new Thread(() -> {
                long n = 0;
                long beginWait = start - System.nanoTime();
                if (beginWait > 0) LockSupport.parkNanos(beginWait);
                while (System.nanoTime() < end && n < (long) rate * seconds / 2) {
                    span(tracer);
                    n++;
                    if (n % 100 == 0) {
                        long due = start + n * 2_000_000_000L / rate;
                        long wait = due - System.nanoTime();
                        if (wait > 0) LockSupport.parkNanos(wait);
                    }
                }
                counts[idx] = n;
            }, "generator-" + i);
            threads[i].start();
        }
        for (Thread t : threads) t.join();
        return counts[0] + counts[1];
    }

    static List<SpanData> makeBatch(int size) {
        List<SpanData> result = new ArrayList<>();
        SpanProcessor capture = new SpanProcessor() {
            public void onStart(Context context, ReadWriteSpan span) {}
            public boolean isStartRequired() { return false; }
            public void onEnd(ReadableSpan span) { result.add(span.toSpanData()); }
            public boolean isEndRequired() { return true; }
        };
        try (SdkTracerProvider provider = SdkTracerProvider.builder().addSpanProcessor(capture).build()) {
            Tracer tracer = provider.get("sdk-capacity");
            for (int i = 0; i < size; i++) span(tracer);
        }
        if (result.size() != size) throw new IllegalStateException("batch generation failed");
        return result;
    }

    static long direct(CountingExporter exporter, List<SpanData> batch, int seconds) {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        long submitted = 0;
        while (System.nanoTime() < end) {
            CompletableResultCode result = exporter.export(batch).join(35, TimeUnit.SECONDS);
            submitted += batch.size();
            if (!result.isDone()) throw new IllegalStateException("export did not complete");
        }
        return submitted;
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0], protocol = args[1], endpoint = args[2];
        int batch = Integer.parseInt(args[3]), rate = Integer.parseInt(args[4]), seconds = Integer.parseInt(args[5]);
        SpanExporter raw = "grpc".equals(protocol)
                ? OtlpGrpcSpanExporter.builder().setEndpoint(endpoint).setTimeout(1, TimeUnit.SECONDS).build()
                : OtlpHttpSpanExporter.builder().setEndpoint(endpoint + "/v1/traces").setTimeout(1, TimeUnit.SECONDS).build();
        CountingExporter exporter = new CountingExporter(raw);
        SdkTracerProvider provider = null;
        List<SpanData> data = null;
        Tracer tracer = null;
        if ("batch".equals(mode)) {
            provider = SdkTracerProvider.builder().addSpanProcessor(BatchSpanProcessor.builder(exporter)
                    .setMaxQueueSize(65536).setMaxExportBatchSize(batch)
                    .setScheduleDelay(200, TimeUnit.MILLISECONDS).build()).build();
            tracer = provider.get("sdk-capacity");
            generate(tracer, rate, 5);
            if (!provider.forceFlush().join(45, TimeUnit.SECONDS).isSuccess()) throw new IllegalStateException("warmup flush failed");
        } else {
            data = makeBatch(batch);
            direct(exporter, data, 5);
        }
        // Separate warmup and measurement windows, including delayed exporter callbacks.
        Thread.sleep(1000);
        long[] before = exporter.snapshot();
        System.out.println("READY");
        System.out.flush();
        if (System.in.read() < 0) throw new IllegalStateException("no start signal");
        long start = System.nanoTime();
        long generated = "batch".equals(mode) ? generate(tracer, rate, seconds) : direct(exporter, data, seconds);
        double elapsed = (System.nanoTime() - start) / 1e9;
        boolean flushed = provider == null || provider.forceFlush().join(45, TimeUnit.SECONDS).isSuccess();
        if (provider != null) provider.shutdown().join(45, TimeUnit.SECONDS);
        else exporter.shutdown().join(45, TimeUnit.SECONDS);
        long[] after = exporter.snapshot();
        System.out.printf(Locale.ROOT,
            "SDK_RESULT {\"generated\":%d,\"seconds\":%.6f,\"attempted\":%d,\"export_succeeded\":%d,\"export_failed\":%d,\"batches\":%d,\"flush_success\":%s}%n",
            generated, elapsed, after[0]-before[0], after[1]-before[1], after[2]-before[2], after[3]-before[3], flushed);
        if (!flushed) System.exit(2);
    }
}
