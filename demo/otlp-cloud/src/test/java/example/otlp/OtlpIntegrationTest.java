package example.otlp;

import com.sun.net.httpserver.HttpExchange;
import com.google.protobuf.ByteString;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.metrics.v1.HistogramDataPoint;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;
import org.junit.Test;
import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.core.server.HttpServer;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/** Real HTTP client -> generated Feat Cloud -> official exporter -> protobuf receiver. */
public class OtlpIntegrationTest {
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String TRACE_ID_2 = "aabbccddeeff00112233445566778899";
    private static final String PARENT_ID = "00f067aa0ba902b7";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-" + PARENT_ID + "-01";
    private final ConcurrentLinkedQueue<ExportTraceServiceRequest> traces = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<ExportMetricsServiceRequest> metrics = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

    @Test
    public void compiledProfilesAndOtlpWireProtocol() throws Exception {
        assertGeneratedProfiles();
        com.sun.net.httpserver.HttpServer collector = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> receive(exchange, true));
        collector.createContext("/v1/metrics", exchange -> receive(exchange, false));
        collector.start();
        String[] props = {"feat.profiles.active", "otel.exporter.otlp.endpoint", "otel.exporter.otlp.protocol",
                "otel.traces.exporter", "otel.metrics.exporter", "otel.service.name", "otel.bsp.schedule.delay",
                "otel.metric.export.interval", "otel.traces.sampler", "otel.propagators"};
        String[] before = new String[props.length];
        for (int i = 0; i < props.length; i++) {
            before[i] = System.getProperty(props[i]);
        }
        try {
            System.setProperty("otel.exporter.otlp.endpoint", "http://127.0.0.1:" + collector.getAddress().getPort());
            System.setProperty("otel.exporter.otlp.protocol", "http/protobuf");
            System.setProperty("otel.traces.exporter", "otlp");
            System.setProperty("otel.metrics.exporter", "otlp");
            System.setProperty("otel.service.name", "feat-otlp-test");
            System.setProperty("otel.bsp.schedule.delay", "100");
            System.setProperty("otel.metric.export.interval", "100");
            System.setProperty("otel.traces.sampler", "parentbased_always_on");
            System.setProperty("otel.propagators", "tracecontext");

            int port = freePort();
            HttpServer server = start("dev", port);
            try {
                assertEquals("00000000000000000000000000000000:dev", get(port, "/orders/dev", TRACEPARENT, 200));
            } finally {
                server.shutdown();
            }
            assertTrue("disabled profile must not export spans", traces.isEmpty());
            assertTrue("disabled profile must not export metrics", metrics.isEmpty());

            port = freePort();
            server = start("prod", port);
            try {
                assertEquals(TRACE_ID + ":123", get(port, "/orders/123", TRACEPARENT, 200));
                assertEquals(TRACE_ID + ":456", get(port, "/orders/456", TRACEPARENT, 200));
                String root = get(port, "/orders/root", null, 200).split(":")[0];
                assertNotEquals(TRACE_ID, root);
                assertNotEquals("00000000000000000000000000000000", root);
                assertTrue(get(port, "/orders/async/789", TRACEPARENT, 200).contains("789"));
                get(port, "/orders/error", TRACEPARENT, 500);
                get(port, "/orders/async-error", TRACEPARENT, 500);
                get(port, "/orders/missing", TRACEPARENT, 404);
                // Two requests on the very same connection must not share a previous request's Context.
                try (Socket connection = new Socket("127.0.0.1", port)) {
                    connection.setSoTimeout(5000);
                    BufferedInputStream in = new BufferedInputStream(connection.getInputStream());
                    assertEquals(TRACE_ID + ":keep1", keepAlive(connection, in, "/orders/keep1", TRACEPARENT));
                    assertEquals(TRACE_ID_2 + ":keep2", keepAlive(connection, in, "/orders/keep2",
                            "00-" + TRACE_ID_2 + "-" + PARENT_ID + "-01"));
                }
            } finally {
                server.shutdown();
            }
            await(() -> spans().size() >= 9 && !metrics.isEmpty());
            List<Span> spans = spans();
            assertEquals("one span per reached route", 9, spans.size());
            assertEquals(9, spans.stream().map(Span::getSpanId).distinct().count());
            List<Span> orders = spans.stream().filter(s -> s.getName().equals("GET /orders/{id}")).collect(Collectors.toList());
            assertEquals(5, orders.size());
            List<Span> children = orders.stream().filter(s -> TRACE_ID.equals(hex(s.getTraceId()))).collect(Collectors.toList());
            assertEquals(3, children.size());
            assertEquals(1L, orders.stream().filter(s -> TRACE_ID_2.equals(hex(s.getTraceId()))
                    && PARENT_ID.equals(hex(s.getParentSpanId()))).count());
            for (Span span : children) {
                assertEquals(PARENT_ID, hex(span.getParentSpanId()));
                assertEquals(Span.SpanKind.SPAN_KIND_SERVER, span.getKind());
                assertEquals("/orders/{id}", attribute(span, "http.route"));
                assertEquals("200", attribute(span, "http.response.status_code"));
                assertEquals(Status.StatusCode.STATUS_CODE_UNSET, span.getStatus().getCode());
            }
            Span async = named(spans, "GET /orders/async/{id}");
            assertEquals(PARENT_ID, hex(async.getParentSpanId()));
            assertTrue("span includes actual delayed completion", async.getEndTimeUnixNano() - async.getStartTimeUnixNano() >= 40_000_000);
            for (String name : new String[]{"GET /orders/error", "GET /orders/async-error"}) {
                Span error = named(spans, name);
                assertEquals(Status.StatusCode.STATUS_CODE_ERROR, error.getStatus().getCode());
                assertEquals("500", attribute(error, "http.response.status_code"));
            }
            Span missing = named(spans, "GET /orders/missing");
            assertEquals("404", attribute(missing, "http.response.status_code"));
            assertEquals(Status.StatusCode.STATUS_CODE_UNSET, missing.getStatus().getCode());
            assertEquals(5L, histogramCount("/orders/{id}", "200"));
            assertEquals(1L, histogramCount("/orders/error", "500"));
            assertEquals(1L, histogramCount("/orders/async-error", "500"));
            assertEquals(1L, histogramCount("/orders/async/{id}", "200"));
            assertEquals(1L, histogramCount("/orders/missing", "404"));
            assertTrue("service name exported", traces.stream().flatMap(t -> t.getResourceSpansList().stream())
                    .anyMatch(r -> r.getResource().getAttributesList().stream().anyMatch(k -> k.getKey().equals("service.name") && k.getValue().getStringValue().equals("feat-otlp-test"))));
            assertTrue("receiver errors: " + errors, errors.isEmpty());

            traces.clear();
            metrics.clear();
            port = freePort();
            server = start("metrics", port);
            try {
                assertEquals("00000000000000000000000000000000:metric", get(port, "/orders/metric", null, 200));
            } finally {
                server.shutdown();
            }
            await(() -> !metrics.isEmpty());
            assertTrue("metrics-only profile must not export spans", traces.isEmpty());
            assertEquals(1, histogramCount("/orders/{id}", "200"));

            traces.clear();
            metrics.clear();
            port = freePort();
            server = start("traces", port);
            try {
                assertEquals(TRACE_ID + ":trace", get(port, "/orders/trace", TRACEPARENT, 200));
            } finally {
                server.shutdown();
            }
            await(() -> !traces.isEmpty());
            assertTrue("traces-only profile must not export metrics", metrics.isEmpty());
            assertEquals(1, spans().size());
            assertTrue("receiver errors: " + errors, errors.isEmpty());
        } finally {
            collector.stop(0);
            for (int i = 0; i < props.length; i++) {
                if (before[i] == null) {
                    System.clearProperty(props[i]);
                } else {
                    System.setProperty(props[i], before[i]);
                }
            }
        }
    }

    private void assertGeneratedProfiles() throws IOException {
        Path directory = Paths.get("target/generated-sources/annotations");
        List<Path> sources;
        try (Stream<Path> files = Files.walk(directory)) {
            sources = files.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
        boolean prod = false, dev = false;
        for (Path source : sources) {
            String name = source.getFileName().toString();
            String code = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
            if (name.contains("Prod")) {
                prod |= code.contains("tech.smartboot.feat.otlp.OtlpRuntime");
            }
            if (name.contains("Dev")) {
                dev = true;
                assertFalse(code.contains("tech.smartboot.feat.otlp.OtlpRuntime"));
            }
            if (name.equals("FeatApplication.java") || name.equals("OrdersControllerCloudService.java")) {
                assertFalse(code.contains("tech.smartboot.feat.otlp.OtlpRuntime"));
            }
        }
        assertTrue("enabled profile did not generate OTLP wiring", prod);
        assertTrue("missing disabled profile fixture", dev);
    }

    private static HttpServer start(String profile, int port) {
        System.setProperty("feat.profiles.active", profile);
        return FeatCloud.cloudServer(opts -> opts.threadNum(2)).listen(port);
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String keepAlive(Socket socket, InputStream in, String path, String traceparent) throws IOException {
        socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nConnection: keep-alive\r\n"
                + "traceparent: " + traceparent + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
        String line = line(in);
        assertTrue(line, line.startsWith("HTTP/1.1 200"));
        int length = -1;
        while (!(line = line(in)).isEmpty()) {
            if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                length = Integer.parseInt(line.substring("content-length:".length()).trim());
            }
        }
        assertTrue("response must declare its length", length >= 0);
        byte[] body = new byte[length];
        new java.io.DataInputStream(in).readFully(body);
        return new String(body, StandardCharsets.UTF_8);
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                return new String(buffer.toByteArray(), StandardCharsets.US_ASCII).trim();
            }
            buffer.write(b);
        }
        throw new IOException("connection closed before response headers");
    }

    private static String get(int port, String path, String traceparent, int expected) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(5000);
        if (traceparent != null) {
            connection.setRequestProperty("traceparent", traceparent);
        }
        try {
            assertEquals(path, expected, connection.getResponseCode());
            try (InputStream in = expected >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                return in == null ? "" : new String(read(in), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    private void receive(HttpExchange exchange, boolean trace) throws IOException {
        try {
            assertEquals("POST", exchange.getRequestMethod());
            assertTrue(exchange.getRequestHeaders().getFirst("Content-Type").contains("application/x-protobuf"));
            byte[] bytes = read(exchange.getRequestBody());
            if (trace) {
                traces.add(ExportTraceServiceRequest.parseFrom(bytes));
            } else {
                metrics.add(ExportMetricsServiceRequest.parseFrom(bytes));
            }
            exchange.sendResponseHeaders(200, -1);
        } catch (Throwable error) {
            errors.add(error);
            exchange.sendResponseHeaders(400, -1);
        } finally {
            exchange.close();
        }
    }

    private List<Span> spans() {
        return traces.stream().flatMap(t -> t.getResourceSpansList().stream())
                .flatMap(r -> r.getScopeSpansList().stream()).flatMap(s -> s.getSpansList().stream())
                .collect(Collectors.toList());
    }

    private static Span named(List<Span> spans, String name) {
        return spans.stream().filter(s -> name.equals(s.getName())).findFirst()
                .orElseThrow(() -> new AssertionError("Missing span " + name));
    }

    private long histogramCount(String route, String status) {
        List<HistogramDataPoint> points = new ArrayList<>();
        metrics.forEach(request -> request.getResourceMetricsList().forEach(resource ->
                resource.getScopeMetricsList().forEach(scope -> scope.getMetricsList().forEach(metric -> {
                    if (metric.getName().equals("http.server.request.duration")) {
                        assertEquals("s", metric.getUnit());
                        points.addAll(metric.getHistogram().getDataPointsList());
                    }
                }))));
        return points.stream()
                .filter(p -> route.equals(attribute(p.getAttributesList(), "http.route"))
                        && status.equals(attribute(p.getAttributesList(), "http.response.status_code")))
                .mapToLong(HistogramDataPoint::getCount).max().orElse(0);
    }

    private static String attribute(Span s, String key) {
        return attribute(s.getAttributesList(), key);
    }

    private static String attribute(List<KeyValue> attributes, String key) {
        return attributes.stream().filter(k -> k.getKey().equals(key)).map(k ->
                k.getValue().hasIntValue() ? Long.toString(k.getValue().getIntValue()) : k.getValue().getStringValue())
                .findFirst().orElse("");
    }

    private static String hex(ByteString value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.toByteArray()) {
            out.append(String.format("%02x", b & 0xff));
        }
        return out.toString();
    }

    private static byte[] read(InputStream stream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = stream.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void await(java.util.function.BooleanSupplier predicate) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!predicate.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertTrue("timed out waiting for OTLP export", predicate.getAsBoolean());
    }
}
