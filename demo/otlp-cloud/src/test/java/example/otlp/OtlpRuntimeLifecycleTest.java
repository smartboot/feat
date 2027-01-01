package example.otlp;

import io.opentelemetry.api.trace.Span;
import org.junit.Test;
import tech.smartboot.feat.otlp.OtlpRuntime;
import tech.smartboot.feat.router.RouterHandler;

import static org.junit.Assert.*;

public class OtlpRuntimeLifecycleTest {
    @Test
    public void closeBeforeStartAndAfterFailedStart() {
        OtlpRuntime runtime = new OtlpRuntime();
        runtime.close();
        runtime.close();
        assertThrows(IllegalStateException.class, () -> runtime.start(true, false));
        assertThrows(IllegalStateException.class, () -> runtime.getTracer("test"));

        String key = "otel.traces.exporter";
        String before = System.getProperty(key);
        OtlpRuntime failed = new OtlpRuntime();
        try {
            System.setProperty(key, "invalid-for-test");
            assertThrows(RuntimeException.class, () -> failed.start(true, false));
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
        try (OtlpRuntime runtime = new OtlpRuntime()) {
            assertThrows(IllegalStateException.class, () -> runtime.getTracer("test"));
            assertSame(runtime, runtime.start(false, false));
            assertSame(runtime, runtime.start(false, false));
            Span span = runtime.getTracer("test").spanBuilder("noop").startSpan();
            assertFalse(span.isRecording());
            span.end();
            runtime.getMeter("test").counterBuilder("noop").build().add(1);
            RouterHandler delegate = context -> {};
            assertSame(delegate, runtime.instrument("/test", delegate));
        }
    }
}
