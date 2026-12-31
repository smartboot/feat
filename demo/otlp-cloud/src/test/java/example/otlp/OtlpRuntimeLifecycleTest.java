package example.otlp;

import io.opentelemetry.api.trace.Span;
import org.junit.Test;
import tech.smartboot.feat.otlp.OtlpRuntime;
import tech.smartboot.feat.core.server.HttpHandler;

import static org.junit.Assert.*;

public class OtlpRuntimeLifecycleTest {
    private static final OtlpRuntime.Route ROUTE = new OtlpRuntime.Route("/test") {
        @Override
        public void handle(tech.smartboot.feat.router.Context context) {
        }
    };

    @Test
    public void closeBeforeStartAndAfterFailedStart() {
        OtlpRuntime runtime = new OtlpRuntime();
        runtime.close();
        runtime.close();
        assertThrows(IllegalStateException.class, runtime::start);
        assertThrows(IllegalStateException.class, runtime::getTracer);

        String key = "otel.traces.exporter";
        String before = System.getProperty(key);
        OtlpRuntime failed = new OtlpRuntime();
        try {
            System.setProperty(key, "invalid-for-test");
            assertThrows(RuntimeException.class, failed::start);
            failed.close();
            failed.close();
        } finally {
            if (before == null) System.clearProperty(key);
            else System.setProperty(key, before);
            failed.close();
        }
    }

    @Test
    public void bothSignalsOffDoNotCreateSdkOrWrapRoutes() {
        try (OtlpRuntime runtime = new OtlpRuntime().traces(false).metrics(false)) {
            assertThrows(IllegalStateException.class, runtime::getTracer);
            assertSame(runtime, runtime.start());
            assertSame(runtime, runtime.start());
            assertFalse(runtime.isTracingEnabled());
            Span span = runtime.getTracer("test").spanBuilder("noop").startSpan();
            assertFalse(span.isRecording());
            span.end();
            runtime.getMeter("test").counterBuilder("noop").build().add(1);
            HttpHandler delegate = context -> {};
            assertSame(delegate, runtime.instrument(ROUTE, delegate));
            assertThrows(IllegalStateException.class, () -> runtime.setTraces(true));
        }
    }

    @Test
    public void standardSdkDisableBypassesInstrumentationEvenWithSignalsOn() {
        String key = "otel.sdk.disabled";
        String before = System.getProperty(key);
        try (OtlpRuntime runtime = new OtlpRuntime().traces(true).metrics(true)) {
            System.setProperty(key, "true");
            runtime.start();
            assertFalse(runtime.isTracingEnabled());
            assertFalse(runtime.getTracer("test").spanBuilder("disabled").startSpan().isRecording());
            HttpHandler handler = context -> {};
            assertSame(handler, runtime.instrument(ROUTE, handler));
        } finally {
            if (before == null) System.clearProperty(key); else System.setProperty(key, before);
        }
    }

}
