package example.otlp;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import tech.smartboot.feat.cloud.CloudService;
import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.core.server.HttpServer;
import tech.smartboot.feat.otlp.OtlpRuntime;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.*;

/** Compile independent AOT modules, then exercise their real ServiceLoader lifecycle in both orders. */
public class OtlpMultiModuleTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final String SERVICES = "META-INF/services/" + CloudService.class.getName();
    private static final Map<String, OtlpRuntime> INJECTED = new HashMap<>();
    private static final Map<String, OtlpRuntime> INITIALIZED = new HashMap<>();
    private static final List<String> DESTROYED = new ArrayList<>();
    private static final List<String> TRACED_DURING_DESTROY = new ArrayList<>();
    private static String failAutowired;
    private static String failInit;
    private static String failDestroy;
    private static String failFactory;
    private static OtlpRuntime factoryFailureRuntime;

    public static Object methodBean(String module, OtlpRuntime runtime) {
        if (!"Disabled".equals(module)) {
            // Each enabled module's factory runs at or after the SDK owner's initialization.
            assertTrue("SDK must already be running in the enabled module's factory", runtime.isTracingEnabled());
        }
        if (module.equals(failFactory)) {
            // For the failure fixture, the disabled module runs before the SDK owner.
            if ("Disabled".equals(module)) {
                assertThrows(IllegalStateException.class, runtime::getTracer);
            }
            factoryFailureRuntime = runtime;
            throw new IllegalStateException("factory-" + module);
        }
        return new Object();
    }

    public static void injected(String module, OtlpRuntime runtime) {
        INJECTED.put(module, runtime);
        assertTrue("SDK must be running before every module's dependency injection", runtime.isTracingEnabled());
        Span span = runtime.getTracer("test").spanBuilder("inject-" + module).startSpan();
        assertTrue(span.isRecording());
        span.end();
        if (module.equals(failAutowired)) {
            throw new IllegalStateException("autowire-" + module);
        }
    }

    public static void initialized(String module, OtlpRuntime runtime) {
        assertTrue("all modules must see the final tracing configuration", runtime.isTracingEnabled());
        Span span = runtime.getTracer("test").spanBuilder("init-" + module).startSpan();
        assertTrue(span.isRecording());
        span.end();
        INITIALIZED.put(module, runtime);
        if (module.equals(failInit)) throw new IllegalStateException("startup-" + module);
    }

    public static void destroyed(String module, OtlpRuntime runtime) {
        if (runtime == null || INITIALIZED.get(module) != runtime) return;
        DESTROYED.add(module);
        // Only the owner guarantees SDK availability during its own destruction.
        Tracer tracer;
        try {
            tracer = runtime.getTracer("test");
        } catch (IllegalStateException closed) {
            tracer = null;
        }
        if (tracer != null) {
            Span span = tracer.spanBuilder("destroy-" + module).startSpan();
            assertTrue(span.isRecording());
            span.end();
            TRACED_DURING_DESTROY.add(module);
        }
        if (module.equals(failDestroy)) throw new IllegalStateException("destroy-" + module);
    }

    @Test
    public void sharedBeanAcrossIndependentModules() throws Exception {
        URL a = compile("A", true, true, false);
        // Independent compilations currently use a second-resolution package name.
        Thread.sleep(1100);
        URL b = compile("B", true, false, true);
        Thread.sleep(1100);
        URL disabled = compile("Disabled", false, false, false);
        Set<String> metricRoutes = ConcurrentHashMap.newKeySet();
        List<Throwable> errors = new java.util.concurrent.CopyOnWriteArrayList<>();
        com.sun.net.httpserver.HttpServer collector = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/metrics", exchange -> {
            try {
                ExportMetricsServiceRequest.parseFrom(read(exchange.getRequestBody())).getResourceMetricsList().forEach(resource ->
                        resource.getScopeMetricsList().forEach(scope -> scope.getMetricsList().stream()
                                .filter(metric -> metric.getName().equals("http.server.request.duration"))
                                .forEach(metric -> metric.getHistogram().getDataPointsList().forEach(point -> point.getAttributesList().stream()
                                        .filter(attr -> attr.getKey().equals("http.route"))
                                        .forEach(attr -> metricRoutes.add(attr.getValue().getStringValue()))))));
                exchange.sendResponseHeaders(200, -1);
            } catch (Throwable failure) {
                errors.add(failure);
                exchange.sendResponseHeaders(400, -1);
            } finally {
                exchange.close();
            }
        });
        collector.start();
        Map<String, String> properties = new HashMap<>();
        properties.put("feat.profiles.active", "");
        properties.put("otel.sdk.disabled", "false");
        properties.put("otel.traces.exporter", "none");
        properties.put("otel.traces.sampler", "always_on");
        properties.put("otel.metrics.exporter", "otlp");
        properties.put("otel.exporter.otlp.protocol", "http/protobuf");
        properties.put("otel.exporter.otlp.endpoint", "http://127.0.0.1:" + collector.getAddress().getPort());
        properties.put("otel.metric.export.interval", "60000");
        Map<String, String> previous = new HashMap<>();
        properties.forEach((key, value) -> previous.put(key, System.setProperty(key, value)));
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try {
            OtlpRuntime last = null;
            for (URL[] order : new URL[][]{{a, b, disabled}, {b, a, disabled}, {disabled, a, b}, {disabled, b, a}}) {
                INJECTED.clear();
                INITIALIZED.clear();
                DESTROYED.clear();
                TRACED_DURING_DESTROY.clear();
                metricRoutes.clear();
                try (URLClassLoader modules = moduleLoader(order, original)) {
                    Thread.currentThread().setContextClassLoader(modules);
                    int port = freePort();
                    HttpServer server = FeatCloud.cloudServer(opts -> opts.threadNum(2)).listen(port);
                    OtlpRuntime runtime;
                    try {
                        runtime = INITIALIZED.get("A");
                        assertNotNull(runtime);
                        assertSame(runtime, INITIALIZED.get("B"));
                        // An uninstrumented module can use the shared Bean too.
                        assertSame(runtime, INITIALIZED.get("Disabled"));
                        assertNotSame(last, runtime);
                        assertEquals("true", get(port, "/A"));
                        assertEquals("true", get(port, "/B"));
                        assertEquals("false", get(port, "/Disabled"));
                        failDestroy = "A"; // both owner and non-owner cleanup failures, across the two orders
                    } finally {
                        server.shutdown();
                        failDestroy = null;
                    }
                    List<String> moduleOrder = new ArrayList<>();
                    for (URL url : order) {
                        moduleOrder.add(url.equals(a) ? "A" : url.equals(b) ? "B" : "Disabled");
                    }
                    String owner = order[0].equals(disabled) ? moduleOrder.get(1) : moduleOrder.get(0);
                    assertEquals(moduleOrder, DESTROYED);
                    assertEquals(moduleOrder.subList(0, moduleOrder.indexOf(owner) + 1), TRACED_DURING_DESTROY);
                    assertEquals(3, INJECTED.size());
                    for (OtlpRuntime injected : INJECTED.values()) {
                        assertSame(runtime, injected);
                    }
                    assertThrows(IllegalStateException.class, runtime::getTracer);
                    assertEquals(new HashSet<>(Arrays.asList("/A", "/B")), metricRoutes);
                    assertTrue(errors.toString(), errors.isEmpty());
                    last = runtime;
                }
            }
            // A method Bean can fail before SDK startup (an earlier disabled module)
            // or after startup (the owner and subsequent enabled module).
            for (String module : Arrays.asList("Disabled", "A", "B")) {
                INJECTED.clear();
                INITIALIZED.clear();
                failFactory = module;
                factoryFailureRuntime = null;
                try (URLClassLoader modules = moduleLoader(new URL[]{disabled, a, b}, original)) {
                    Thread.currentThread().setContextClassLoader(modules);
                    RuntimeException failure = assertThrows(RuntimeException.class, () -> FeatCloud.cloudServer());
                    assertEquals("factory-" + module, failure.getCause().getMessage());
                    assertNotNull(factoryFailureRuntime);
                    assertTrue(INJECTED.isEmpty());
                    assertTrue(INITIALIZED.isEmpty());
                    assertThrows(IllegalStateException.class, factoryFailureRuntime::start);
                } finally {
                    failFactory = null;
                    factoryFailureRuntime = null;
                }
            }
            // All autowiring now runs after SDK startup, even for a disabled module before the owner.
            for (String module : Arrays.asList("Disabled", "A", "B")) {
                INJECTED.clear();
                INITIALIZED.clear();
                DESTROYED.clear();
                TRACED_DURING_DESTROY.clear();
                failAutowired = module;
                try (URLClassLoader modules = moduleLoader(new URL[]{disabled, a, b}, original)) {
                    Thread.currentThread().setContextClassLoader(modules);
                    RuntimeException failure = assertThrows(RuntimeException.class, () -> FeatCloud.cloudServer());
                    assertEquals("autowire-" + module, failure.getCause().getMessage());
                    assertTrue(INITIALIZED.isEmpty());
                    OtlpRuntime runtime = INJECTED.get(module);
                    assertNotNull(runtime);
                    assertThrows(IllegalStateException.class, runtime::start);
                } finally {
                    failAutowired = null;
                }
            }
            // A user-supplied normal Bean is not an implicit lifecycle owner.
            INITIALIZED.clear();
            DESTROYED.clear();
            TRACED_DURING_DESTROY.clear();
            try (URLClassLoader modules = moduleLoader(new URL[]{a, b}, original)) {
                Thread.currentThread().setContextClassLoader(modules);
                try (OtlpRuntime external = new OtlpRuntime()) {
                    RuntimeException failure = assertThrows(RuntimeException.class,
                            () -> FeatCloud.cloudServer(opts -> opts.registerBean("otlpRuntime", external)));
                    assertTrue(failure.getCause().getMessage().contains("duplicated name[otlpRuntime]"));
                    assertTrue(INITIALIZED.isEmpty());
                    assertThrows(IllegalStateException.class, external::getTracer);
                    assertSame(external, external.start()); // the caller still owns it
                }
                RuntimeException failure = assertThrows(RuntimeException.class,
                        () -> FeatCloud.cloudServer(opts -> opts.registerBean("otlpRuntime", new Object())));
                assertTrue(failure.getCause().getMessage().contains("duplicated name[otlpRuntime]"));
            }
            // Fail the second module's PostConstruct in each loading order. The owner
            // closes during rollback, and later modules still receive their destroy callbacks.
            for (URL[] order : new URL[][]{{a, b}, {b, a}}) {
                INITIALIZED.clear();
                DESTROYED.clear();
                TRACED_DURING_DESTROY.clear();
                failInit = order[0].equals(a) ? "B" : "A";
                try (URLClassLoader modules = moduleLoader(order, original)) {
                    Thread.currentThread().setContextClassLoader(modules);
                    RuntimeException failure = assertThrows(RuntimeException.class, () -> FeatCloud.cloudServer());
                    assertEquals("startup-" + failInit, failure.getCause().getMessage());
                    OtlpRuntime runtime = INITIALIZED.get("A");
                    assertNotNull(runtime);
                    assertSame(runtime, INITIALIZED.get("B"));
                    String owner = order[0].equals(a) ? "A" : "B";
                    assertEquals(Arrays.asList(owner, failInit), DESTROYED);
                    assertEquals(Arrays.asList(owner), TRACED_DURING_DESTROY);
                    assertThrows(IllegalStateException.class, runtime::getTracer);
                }
            }
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            previous.forEach((key, value) -> {
                if (value == null) System.clearProperty(key); else System.setProperty(key, value);
            });
            failAutowired = null;
            failFactory = null;
            factoryFailureRuntime = null;
            failInit = null;
            failDestroy = null;
            INJECTED.clear();
            INITIALIZED.clear();
            DESTROYED.clear();
            TRACED_DURING_DESTROY.clear();
            collector.stop(0);
        }
    }

    private URL compile(String name, boolean enabled, boolean traces, boolean metrics) throws IOException {
        Path root = temp.newFolder(name).toPath();
        Path classes = Files.createDirectory(root.resolve("classes"));
        Path generated = Files.createDirectory(root.resolve("generated"));
        Files.write(classes.resolve("feat.yml"), ("feat:\n  observability:\n    otlp:\n      enabled: " + enabled
                + "\n      traces: " + traces + "\n      metrics: " + metrics + "\n").getBytes(StandardCharsets.UTF_8));
        String className = name + "Controller";
        Path source = root.resolve(className + ".java");
        String java = "package fixture;\nimport tech.smartboot.feat.cloud.annotation.*;\n"
                + "import io.opentelemetry.api.trace.Span;\n"
                + "@Controller public class " + className + " {\n"
                + "@Autowired private tech.smartboot.feat.otlp.OtlpRuntime otlpRuntime;\n"
                + "@Bean public Object factory" + name + "(tech.smartboot.feat.otlp.OtlpRuntime otlpRuntime) { return example.otlp.OtlpMultiModuleTest.methodBean(\"" + name + "\", otlpRuntime); }\n"
                + "public void setOtlpRuntime(tech.smartboot.feat.otlp.OtlpRuntime value) { otlpRuntime = value; example.otlp.OtlpMultiModuleTest.injected(\"" + name + "\", value); }\n"
                + "@PostConstruct public void init() { example.otlp.OtlpMultiModuleTest.initialized(\"" + name + "\", otlpRuntime); }\n"
                + "@PreDestroy public void destroy() { example.otlp.OtlpMultiModuleTest.destroyed(\"" + name + "\", otlpRuntime); }\n"
                + "@RequestMapping(\"/" + name + "\") public String probe() { return String.valueOf(Span.current().getSpanContext().isValid()); }\n}\n";
        Files.write(source, java.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int result = ToolProvider.getSystemJavaCompiler().run(null, output, output,
                "-source", "8", "-target", "8", "-classpath", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                "-processor", "tech.smartboot.feat.cloud.aot.FeatAnnotationProcessor",
                "-d", classes.toString(), "-s", generated.toString(), source.toString());
        assertEquals(output.toString("UTF-8"), 0, result);
        assertTrue(Files.exists(classes.resolve(SERVICES)));
        return classes.toUri().toURL();
    }

    private static URLClassLoader moduleLoader(URL[] urls, ClassLoader parent) {
        return new URLClassLoader(urls, parent) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                // Exclude the surrounding single-module demo's generated CloudService.
                return SERVICES.equals(name) ? findResources(name) : super.getResources(name);
            }
        };
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) { return socket.getLocalPort(); }
    }

    private static String get(int port, String path) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(5000);
        try (InputStream input = connection.getInputStream()) {
            return new String(read(input), StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int length;
        while ((length = input.read(buffer)) != -1) output.write(buffer, 0, length);
        return output.toByteArray();
    }
}
