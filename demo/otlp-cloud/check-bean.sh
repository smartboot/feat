#!/usr/bin/env bash
set -euo pipefail
MVN=${MVN:-mvn}
dir=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/src/main/java/probe" "$work/src/test/java/probe" "$work/src/main/resources"
cp "$dir/pom.xml" "$work/pom.xml"
cat > "$work/src/main/resources/feat.yml" <<'YAML'
feat:
  observability:
    otlp:
      enabled: true
      traces: true
YAML
cat > "$work/src/main/resources/feat-dev.yml" <<'YAML'
feat:
  observability:
    otlp:
      enabled: false
YAML
cat > "$work/src/main/java/probe/LifecycleBean.java" <<'JAVA'
package probe;
import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.annotation.Autowired;
import tech.smartboot.feat.cloud.annotation.PostConstruct;
import tech.smartboot.feat.cloud.annotation.PreDestroy;
import tech.smartboot.feat.otlp.OtlpRuntime;

@Bean
public class LifecycleBean {
    public static OtlpRuntime initialized;
    public static boolean destroyed;
    @Autowired private OtlpRuntime otlpRuntime;
    public void setOtlpRuntime(OtlpRuntime runtime) { this.otlpRuntime = runtime; }

    @PostConstruct
    public void init() {
        otlpRuntime.getTracer("probe").spanBuilder("init").startSpan().end();
        initialized = otlpRuntime;
        if (Boolean.getBoolean("probe.fail")) throw new IllegalStateException("probe startup fail");
    }

    @PreDestroy
    public void destroy() {
        if (initialized == otlpRuntime && initialized != null) {
            otlpRuntime.getTracer("probe").spanBuilder("destroy").startSpan().end();
            destroyed = true;
        }
    }
}
JAVA
cat > "$work/src/test/java/probe/BeanTest.java" <<'JAVA'
package probe;
import java.net.ServerSocket;
import org.junit.Test;
import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.core.server.HttpServer;
import static org.junit.Assert.*;

public class BeanTest {
    @Test public void generatedBeanLifecycle() throws Exception {
        System.setProperty("otel.traces.exporter", "none");
        System.setProperty("otel.metrics.exporter", "none");
        int port;
        try (ServerSocket socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
        HttpServer server = FeatCloud.cloudServer(opts -> opts.threadNum(2)).listen(port);
        try {
            assertNotNull(LifecycleBean.initialized);
            assertNotNull(LifecycleBean.initialized.getTracer("probe"));
        } finally {
            server.shutdown();
        }
        assertTrue("SDK must be usable during business destroy", LifecycleBean.destroyed);
        assertThrows(IllegalStateException.class, () -> LifecycleBean.initialized.getTracer("probe"));

        LifecycleBean.initialized = null;
        LifecycleBean.destroyed = false;
        System.setProperty("probe.fail", "true");
        try {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> FeatCloud.cloudServer());
            assertEquals("probe startup fail", failure.getCause().getMessage());
            assertNotNull(LifecycleBean.initialized);
            assertTrue(LifecycleBean.destroyed);
            assertThrows(IllegalStateException.class, () -> LifecycleBean.initialized.getTracer("probe"));
        } finally {
            System.clearProperty("probe.fail");
        }

        System.setProperty("feat.profiles.active", "dev");
        try {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> FeatCloud.cloudServer());
            assertTrue(failure.getCause().toString(), failure.getCause().toString().contains("bean[otlpRuntime] not ready"));
        } finally {
            System.clearProperty("feat.profiles.active");
        }
    }
}
JAVA
"$MVN" -B -f "$work/pom.xml" clean test
