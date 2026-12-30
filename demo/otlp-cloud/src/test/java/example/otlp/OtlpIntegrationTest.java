package example.otlp;

import com.sun.net.httpserver.HttpExchange;
import com.google.protobuf.ByteString;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.metrics.v1.HistogramDataPoint;
import io.opentelemetry.proto.metrics.v1.NumberDataPoint;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;
import org.junit.Test;
import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.cloud.RestResult;
import tech.smartboot.feat.core.common.HttpStatus;
import tech.smartboot.feat.core.server.HttpResponse;
import tech.smartboot.feat.core.server.HttpServer;
import tech.smartboot.feat.core.server.impl.HttpEndpoint;
import tech.smartboot.feat.router.Chain;
import tech.smartboot.feat.router.Context;
import tech.smartboot.feat.router.Interceptor;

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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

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
                "otel.metric.export.interval", "otel.traces.sampler", "otel.propagators", "probe.traces", "probe.metrics"};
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
                assertEquals(TRACE_ID + ":123", get(port, "/orders/123?secret=no-export", TRACEPARENT, 200));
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
                    assertTrue(keepAlive(connection, in, "/orders/async/keepasync", TRACEPARENT).contains("keepasync"));
                    assertEquals("00000000000000000000000000000000",
                            keepAlive(connection, in, "/orders/untraced", TRACEPARENT));
                }
            } finally {
                server.shutdown();
            }
            await(() -> spans().size() >= 10 && !metrics.isEmpty());
            List<Span> spans = spans();
            assertEquals("one span per reached route", 10, spans.size());
            assertEquals(10, spans.stream().map(Span::getSpanId).distinct().count());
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
                assertTrue(attribute(span, "url.path").startsWith("/orders/"));
                assertFalse(attribute(span, "url.path").contains("?"));
                assertEquals("", attribute(span, "url.query"));
                assertEquals("1.1", attribute(span, "network.protocol.version"));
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
            assertEquals(2L, histogramCount("/orders/async/{id}", "200"));
            assertEquals(1L, histogramCount("/orders/missing", "404"));
            assertEquals(0L, latestActiveGetRequests());
            assertTrue("service name exported", traces.stream().flatMap(t -> t.getResourceSpansList().stream())
                    .anyMatch(r -> r.getResource().getAttributesList().stream().anyMatch(k -> k.getKey().equals("service.name") && k.getValue().getStringValue().equals("feat-otlp-test"))));
            assertTrue("receiver errors: " + errors, errors.isEmpty());

            traces.clear();
            metrics.clear();
            verifyConcurrentAndExceptionalRequests();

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
            assertEquals(0L, latestActiveGetRequests());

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
            verifyDynamicSignals();
            verifyGzipProfile();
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

    private void verifyDynamicSignals() throws Exception {
        traces.clear();
        metrics.clear();
        System.setProperty("probe.traces", "false");
        System.setProperty("probe.metrics", "false");
        int port = freePort();
        HttpServer server = start("dynamic", port);
        try {
            assertEquals("00000000000000000000000000000000:off", get(port, "/orders/off", TRACEPARENT, 200));
            assertTrue(get(port, "/orders/async/off", TRACEPARENT, 200).contains("off"));
        } finally {
            server.shutdown();
        }
        assertTrue(traces.isEmpty());
        assertTrue(metrics.isEmpty());

        System.setProperty("probe.traces", "true");
        port = freePort();
        server = start("dynamic", port);
        try {
            OrdersController.WORKER_ERRORS.clear();
            OrdersController.WORKER_COMPLETIONS.set(0);
            String body = get(port, "/orders/isolated/ok", TRACEPARENT, 200);
            assertAsyncPayload(body, TRACE_ID, "ok");
            await(() -> OrdersController.WORKER_COMPLETIONS.get() == 1);
            assertTrue(OrdersController.WORKER_ERRORS.toString(), OrdersController.WORKER_ERRORS.isEmpty());
        } finally {
            server.shutdown();
        }
        assertEquals(1, spans().size());
        assertTrue(metrics.isEmpty());
        traces.clear();

        System.setProperty("probe.metrics", "true");
        port = freePort();
        server = start("dynamicmetrics", port);
        try {
            assertEquals("00000000000000000000000000000000:metric", get(port, "/orders/metric", TRACEPARENT, 200));
            get(port, "/orders/async/metric", TRACEPARENT, 200);
        } finally {
            server.shutdown();
        }
        assertTrue(traces.isEmpty());
        assertEquals(1, histogramCount("/orders/{id}", "200"));
        assertEquals(1, histogramCount("/orders/async/{id}", "200"));
        metrics.clear();

        System.setProperty("probe.metrics", "false");
        port = freePort();
        server = start("dynamicmetrics", port);
        try {
            get(port, "/orders/off", TRACEPARENT, 200);
        } finally {
            server.shutdown();
        }
        assertTrue(traces.isEmpty());
        assertTrue(metrics.isEmpty());
    }

    @Test
    public void exporterFailureRecoveryAndParentSampling() throws Exception {
        AtomicBoolean healthy = new AtomicBoolean(false);
        CountDownLatch rejectedTraces = new CountDownLatch(1);
        CountDownLatch rejectedMetrics = new CountDownLatch(1);
        com.sun.net.httpserver.HttpServer collector = com.sun.net.httpserver.HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        // A mock Collector must serve both exporters concurrently (JDK 8's default
        // HttpServer executor is single-threaded, unlike a real OTLP Collector).
        ExecutorService receiver = Executors.newFixedThreadPool(4);
        collector.setExecutor(receiver);
        collector.createContext("/v1/traces", exchange -> receiveOrReject(exchange, true, healthy, rejectedTraces));
        collector.createContext("/v1/metrics", exchange -> receiveOrReject(exchange, false, healthy, rejectedMetrics));
        collector.start();
        String[] keys = {"feat.profiles.active", "otel.exporter.otlp.endpoint", "otel.exporter.otlp.protocol",
                "otel.exporter.otlp.headers", "otel.exporter.otlp.timeout", "otel.traces.exporter",
                "otel.metrics.exporter", "otel.bsp.schedule.delay", "otel.metric.export.interval",
                "otel.traces.sampler", "otel.propagators"};
        String[] before = new String[keys.length];
        for (int i = 0; i < keys.length; i++) before[i] = System.getProperty(keys[i]);
        HttpServer server = null;
        try {
            System.setProperty("otel.exporter.otlp.endpoint", "http://127.0.0.1:" + collector.getAddress().getPort());
            System.setProperty("otel.exporter.otlp.protocol", "http/protobuf");
            System.setProperty("otel.exporter.otlp.headers", "X-Feat-Test=local-credential");
            System.setProperty("otel.exporter.otlp.timeout", "5000");
            System.setProperty("otel.traces.exporter", "otlp");
            System.setProperty("otel.metrics.exporter", "otlp");
            System.setProperty("otel.bsp.schedule.delay", "50");
            System.setProperty("otel.metric.export.interval", "100");
            System.setProperty("otel.traces.sampler", "parentbased_always_on");
            System.setProperty("otel.propagators", "tracecontext");
            int port = freePort();
            server = start("prod", port);
            assertEquals(TRACE_ID + ":unavailable", get(port, "/orders/unavailable", TRACEPARENT, 200));
            assertTrue("trace exporter did not reach rejecting receiver", rejectedTraces.await(5, TimeUnit.SECONDS));
            assertTrue("metric exporter did not reach rejecting receiver", rejectedMetrics.await(5, TimeUnit.SECONDS));
            assertEquals(TRACE_ID + ":during", get(port, "/orders/during", TRACEPARENT, 200));
            // A parent that explicitly disabled sampling must keep its trace ID
            // in application context but not produce a backend span; metrics are independent.
            String unsampled = "00-" + TRACE_ID_2 + "-" + PARENT_ID + "-00";
            assertEquals(TRACE_ID_2 + ":unsampled", get(port, "/orders/unsampled", unsampled, 200));
            healthy.set(true);
            assertEquals(TRACE_ID + ":recovered", get(port, "/orders/recovered", TRACEPARENT, 200));
            await(() -> spans().stream().anyMatch(span -> "/orders/recovered".equals(attribute(span, "url.path"))));
            await(() -> histogramCount("/orders/{id}", "200") == 4);
        } finally {
            healthy.set(true);
            if (server != null) server.shutdown();
            // Finish in-flight HTTP exchanges instead of aborting the receiver immediately.
            collector.stop(1);
            receiver.shutdownNow();
            for (int i = 0; i < keys.length; i++) {
                if (before[i] == null) System.clearProperty(keys[i]);
                else System.setProperty(keys[i], before[i]);
            }
        }
        assertFalse("remote unsampled parent must not export", spans().stream()
                .anyMatch(span -> TRACE_ID_2.equals(hex(span.getTraceId()))));
        assertEquals(4, histogramCount("/orders/{id}", "200"));
        assertEquals(0, latestActiveGetRequests());
        assertTrue("receiver errors: " + errors, errors.isEmpty());
    }

    private void receiveOrReject(HttpExchange exchange, boolean trace, AtomicBoolean healthy,
                                 CountDownLatch rejected) throws IOException {
        if (!"local-credential".equals(exchange.getRequestHeaders().getFirst("X-Feat-Test"))) {
            errors.add(new AssertionError("Missing configured OTLP authentication header"));
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        } else if (!healthy.get()) {
            try {
                read(exchange.getRequestBody());
                exchange.sendResponseHeaders(503, -1);
                rejected.countDown();
            } finally {
                exchange.close();
            }
        } else {
            receive(exchange, trace);
        }
    }

    @Test
    public void shutdownWhileMetricExportIsInFlight() throws Exception {
        CountDownLatch inFlight = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService receiver = Executors.newCachedThreadPool();
        ExecutorService shutdown = Executors.newSingleThreadExecutor();
        com.sun.net.httpserver.HttpServer collector = com.sun.net.httpserver.HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        collector.setExecutor(receiver);
        collector.createContext("/v1/traces", exchange -> receive(exchange, true));
        collector.createContext("/v1/metrics", exchange -> {
            try {
                metrics.add(ExportMetricsServiceRequest.parseFrom(read(exchange.getRequestBody())));
                if (inFlight.getCount() != 0) {
                    inFlight.countDown();
                    assertTrue("test receiver never released", release.await(10, TimeUnit.SECONDS));
                }
                exchange.sendResponseHeaders(200, -1);
            } catch (Throwable error) {
                errors.add(error);
                exchange.sendResponseHeaders(400, -1);
            } finally {
                exchange.close();
            }
        });
        collector.start();
        String[] keys = {"feat.profiles.active", "otel.exporter.otlp.endpoint", "otel.exporter.otlp.protocol",
                "otel.traces.exporter", "otel.metrics.exporter", "otel.bsp.schedule.delay",
                "otel.metric.export.interval", "otel.traces.sampler", "otel.propagators"};
        String[] before = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            before[i] = System.getProperty(keys[i]);
        }
        HttpServer server = null;
        OrdersController.PENDING.clear();
        try {
            System.setProperty("otel.exporter.otlp.endpoint", "http://127.0.0.1:" + collector.getAddress().getPort());
            System.setProperty("otel.exporter.otlp.protocol", "http/protobuf");
            System.setProperty("otel.traces.exporter", "otlp");
            System.setProperty("otel.metrics.exporter", "otlp");
            System.setProperty("otel.bsp.schedule.delay", "50");
            System.setProperty("otel.metric.export.interval", "100");
            System.setProperty("otel.traces.sampler", "always_on");
            System.setProperty("otel.propagators", "tracecontext");
            int port = freePort();
            server = start("prod", port);
            get(port, "/orders/warm", TRACEPARENT, 200);
            assertTrue("expected a periodic metric export", inFlight.await(5, TimeUnit.SECONDS));
            try (Socket disconnected = pendingRequest(port, "disconnected");
                 Socket unfinished = pendingRequest(port, "unfinished")) {
                disconnected.setSoLinger(true, 0);
                disconnected.close();
                HttpServer running = server;
                Future<?> closed = shutdown.submit(running::shutdown);
                // Observe both spans while the first metric export is still blocked.
                await(() -> spans().stream().filter(s -> s.getName().equals("GET /orders/pending/{id}")).count() == 2);
                // Keep the exporter busy through the final collection attempt.
                Thread.sleep(300);
                release.countDown();
                closed.get(15, TimeUnit.SECONDS);
                OrdersController.PENDING.get("disconnected").complete();
                OrdersController.PENDING.get("unfinished").complete();
            }
            assertEquals(2, histogramCount("/orders/pending/{id}", ""));
            assertEquals(3, spans().size());
            assertTrue("receiver errors: " + errors, errors.isEmpty());
        } finally {
            release.countDown();
            if (server != null) server.shutdown();
            shutdown.shutdownNow();
            collector.stop(0);
            receiver.shutdownNow();
            OrdersController.PENDING.clear();
            for (int i = 0; i < keys.length; i++) {
                if (before[i] == null) System.clearProperty(keys[i]);
                else System.setProperty(keys[i], before[i]);
            }
        }
    }

    @Test
    public void headerRejectionsWithoutHandlerCompletion() throws Exception {
        com.sun.net.httpserver.HttpServer collector = com.sun.net.httpserver.HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> receive(exchange, true));
        collector.createContext("/v1/metrics", exchange -> receive(exchange, false));
        collector.start();
        String[] keys = {"feat.profiles.active", "otel.exporter.otlp.endpoint", "otel.exporter.otlp.protocol",
                "otel.traces.exporter", "otel.metrics.exporter", "otel.bsp.schedule.delay",
                "otel.metric.export.interval", "otel.traces.sampler", "otel.propagators"};
        String[] before = Arrays.stream(keys).map(System::getProperty).toArray(String[]::new);
        try {
            System.setProperty("otel.exporter.otlp.endpoint", "http://127.0.0.1:" + collector.getAddress().getPort());
            System.setProperty("otel.exporter.otlp.protocol", "http/protobuf");
            System.setProperty("otel.traces.exporter", "otlp");
            System.setProperty("otel.metrics.exporter", "otlp");
            System.setProperty("otel.bsp.schedule.delay", "50");
            System.setProperty("otel.metric.export.interval", "100");
            System.setProperty("otel.traces.sampler", "parentbased_always_on");
            System.setProperty("otel.propagators", "tracecontext");
            java.util.Map<String, String> headerSpans = new java.util.concurrent.ConcurrentHashMap<>();
            for (String profile : Arrays.asList("dev", "prod")) {
                headerSpans.clear();
                System.setProperty("feat.profiles.active", profile);
                int port = freePort();
                java.util.concurrent.atomic.AtomicInteger bodyCalls = new java.util.concurrent.atomic.AtomicInteger();
                HttpServer server = FeatCloud.cloudServer(options -> {
                    options.threadNum(2);
                    // Register before the generated routes, just like a real auth interceptor.
                    options.getRouter().addInterceptors(Arrays.asList("/orders/head-closed",
                            "/orders/head-committed", "/orders/head-exception", "/orders/after-head",
                            "/orders/proxy-body", "/not-a-generated-route"), new Interceptor() {
                        @Override
                        public void onHeaderComplete(HttpEndpoint request) throws IOException {
                            String path = request.getRequestURI();
                            headerSpans.put(request.getMethod() + " " + path,
                                    io.opentelemetry.api.trace.Span.current().getSpanContext().getSpanId());
                            if (path.endsWith("after-head") || path.endsWith("proxy-body")) {
                                return;
                            }
                            if (path.endsWith("head-exception")) {
                                throw new IOException("header failure");
                            }
                            boolean close = path.endsWith("head-closed");
                            // Ensure HEAD execution time is part of the rejection's duration.
                            try {
                                Thread.sleep(35);
                            } catch (InterruptedException error) {
                                Thread.currentThread().interrupt();
                                throw new IOException(error);
                            }
                            byte[] body = (close ? "closed" : "committed").getBytes(StandardCharsets.UTF_8);
                            request.getResponse().setHttpStatus(close ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN);
                            request.getResponse().setContentLength(body.length);
                            request.getResponse().write(body);
                            if (close) {
                                request.getResponse().close();
                            } else {
                                request.getResponse().getOutputStream().flush();
                            }
                        }

                        @Override
                        public void intercept(Context context, CompletableFuture<Void> completion, Chain chain) throws Throwable {
                            bodyCalls.incrementAndGet();
                            chain.proceed(context, completion);
                        }
                    });
                });
                server.listen("127.0.0.1", port);
                try {
                    assertEquals("closed", get(port, "/orders/head-closed", TRACEPARENT, 401));
                    try (Socket socket = new Socket("127.0.0.1", port)) {
                        socket.setSoTimeout(5000);
                        BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                        assertEquals("committed", keepAlive(socket, in, "/orders/head-committed", TRACEPARENT, 403));
                        // Same TCP connection, different trace, normal generated route.
                        String expected = profile.equals("prod") ? TRACE_ID_2 : "00000000000000000000000000000000";
                        assertEquals(expected + ":after-head", keepAlive(socket, in, "/orders/after-head",
                                "00-" + TRACE_ID_2 + "-" + PARENT_ID + "-01"));
                    }
                    try (Socket socket = new Socket("127.0.0.1", port)) {
                        socket.setSoTimeout(5000);
                        socket.getOutputStream().write(("GET /orders/head-exception HTTP/1.1\r\nHost: localhost\r\n"
                                + "traceparent: " + TRACEPARENT + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                        // Core closes the connection, rather than writing a synthetic 500.
                        assertEquals(-1, socket.getInputStream().read());
                    }
                    // A matched URL with a different HTTP method falls back to the
                    // uninstrumented default handler, even when auth rejects it.
                    HttpURLConnection wrongMethod = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/orders/head-closed").openConnection();
                    wrongMethod.setRequestMethod("POST");
                    wrongMethod.setConnectTimeout(3000);
                    wrongMethod.setReadTimeout(5000);
                    wrongMethod.setRequestProperty("traceparent", TRACEPARENT);
                    try {
                        assertEquals(401, wrongMethod.getResponseCode());
                    } finally {
                        wrongMethod.disconnect();
                    }
                    assertEquals("committed", get(port, "/not-a-generated-route", TRACEPARENT, 403));
                    assertEquals("0000000000000000", headerSpans.get("POST /orders/head-closed"));
                    assertEquals("0000000000000000", headerSpans.get("GET /not-a-generated-route"));
                    // Disconnect after HEAD, before an asynchronous request body completes.
                    try (Socket socket = new Socket("127.0.0.1", port)) {
                        socket.getOutputStream().write(("POST /orders/proxy-body HTTP/1.1\r\nHost: localhost\r\n"
                                + "Content-Type: application/json\r\nContent-Length: 100\r\n"
                                + "traceparent: " + TRACEPARENT + "\r\n\r\n{").getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                        await(() -> headerSpans.containsKey("POST /orders/proxy-body"));
                    }
                    if (profile.equals("prod")) {
                        await(() -> spans().stream().anyMatch(span -> "POST /orders/proxy-body".equals(span.getName())));
                    }
                    assertEquals(1, bodyCalls.get());
                } finally {
                    server.shutdown();
                }
                if (profile.equals("dev")) {
                    assertTrue(traces.isEmpty());
                    assertTrue(metrics.isEmpty());
                }
            }
            await(() -> spans().size() >= 5 && !metrics.isEmpty());
            assertEquals("exactly one span per rejected or handled request", 5, spans().size());
            for (String path : Arrays.asList("/orders/head-closed", "/orders/head-committed", "/orders/head-exception")) {
                Span span = spans().stream().filter(s -> path.equals(attribute(s, "url.path"))).findFirst()
                        .orElseThrow(() -> new AssertionError("Missing header span " + path));
                assertEquals("GET /orders/{id}", span.getName());
                assertEquals("/orders/{id}", attribute(span, "http.route"));
                assertEquals(hex(span.getSpanId()), headerSpans.get("GET " + path));
                assertEquals(TRACE_ID, hex(span.getTraceId()));
                assertEquals(PARENT_ID, hex(span.getParentSpanId()));
                if (path.endsWith("exception")) {
                    assertEquals(Status.StatusCode.STATUS_CODE_ERROR, span.getStatus().getCode());
                    assertEquals("java.io.IOException", attribute(span, "error.type"));
                    assertEquals("", attribute(span, "http.response.status_code"));
                } else {
                    assertEquals(path.endsWith("closed") ? "401" : "403", attribute(span, "http.response.status_code"));
                    assertEquals(Status.StatusCode.STATUS_CODE_UNSET, span.getStatus().getCode());
                    assertTrue("header latency included", span.getEndTimeUnixNano() - span.getStartTimeUnixNano() >= 25_000_000L);
                }
            }
            Span normal = spans().stream().filter(s -> "/orders/after-head".equals(attribute(s, "url.path"))).findFirst().get();
            assertEquals(TRACE_ID_2, hex(normal.getTraceId()));
            assertEquals(hex(normal.getSpanId()), headerSpans.get("GET /orders/after-head"));
            Span disconnected = named(spans(), "POST /orders/proxy-body");
            assertEquals("connection_closed", attribute(disconnected, "error.type"));
            assertEquals("", attribute(disconnected, "http.response.status_code"));
            assertEquals(TRACE_ID, hex(disconnected.getTraceId()));
            assertEquals(hex(disconnected.getSpanId()), headerSpans.get("POST /orders/proxy-body"));
            assertEquals(1, histogramCount("/orders/{id}", "401"));
            assertEquals(1, histogramCount("/orders/{id}", "403"));
            assertEquals(1, histogramCount("/orders/{id}", ""));
            assertEquals(1, histogramCount("/orders/{id}", "200"));
            assertEquals(0, latestActiveGetRequests());
            assertTrue("receiver errors: " + errors, errors.isEmpty());
        } finally {
            collector.stop(0);
            for (int i = 0; i < keys.length; i++) {
                if (before[i] == null) System.clearProperty(keys[i]);
                else System.setProperty(keys[i], before[i]);
            }
        }
    }

    @Test
    public void httpHandlerProxyIncludesRouterInterceptorAndBodyRead() throws Exception {
        com.sun.net.httpserver.HttpServer collector = com.sun.net.httpserver.HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> receive(exchange, true));
        collector.createContext("/v1/metrics", exchange -> receive(exchange, false));
        collector.start();
        String[] keys = {"feat.profiles.active", "otel.exporter.otlp.endpoint", "otel.exporter.otlp.protocol",
                "otel.traces.exporter", "otel.metrics.exporter", "otel.bsp.schedule.delay",
                "otel.metric.export.interval", "otel.traces.sampler", "otel.propagators"};
        String[] before = Arrays.stream(keys).map(System::getProperty).toArray(String[]::new);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        HttpServer server = null;
        OrdersController.PENDING.clear();
        OrdersController.CLOSE_AFTER_RETURN.set(null);
        try {
            System.setProperty("feat.profiles.active", "prod");
            System.setProperty("otel.exporter.otlp.endpoint", "http://127.0.0.1:" + collector.getAddress().getPort());
            System.setProperty("otel.exporter.otlp.protocol", "http/protobuf");
            System.setProperty("otel.traces.exporter", "otlp");
            System.setProperty("otel.metrics.exporter", "otlp");
            System.setProperty("otel.bsp.schedule.delay", "50");
            System.setProperty("otel.metric.export.interval", "100");
            System.setProperty("otel.traces.sampler", "always_on");
            System.setProperty("otel.propagators", "tracecontext");
            int port = freePort();
            ConcurrentLinkedQueue<String> interceptorTraces = new ConcurrentLinkedQueue<>();
            server = FeatCloud.cloudServer(options -> {
                options.threadNum(2);
                options.getRouter().addInterceptor("/orders/proxy-status", (context, completion, chain) -> {
                    interceptorTraces.add(io.opentelemetry.api.trace.Span.current().getSpanContext().getTraceId());
                    // A synchronous Controller can still have asynchronous HTTP completion.
                    CompletableFuture<Void> routed = new CompletableFuture<>();
                    chain.proceed(context, routed);
                    worker.execute(() -> {
                        try {
                            routed.join();
                            Thread.sleep(70);
                            completion.complete(null);
                        } catch (Throwable error) {
                            completion.completeExceptionally(error);
                        }
                    });
                });
            });
            server.listen("127.0.0.1", port);
            try (Socket socket = new Socket("127.0.0.1", port)) {
                socket.setSoTimeout(5000);
                BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                assertEquals(TRACE_ID, keepAlive(socket, in, "/orders/proxy-status", TRACEPARENT, 201));
                assertEquals(TRACE_ID_2 + ":after", keepAlive(socket, in, "/orders/after",
                        "00-" + TRACE_ID_2 + "-" + PARENT_ID + "-01"));
            }
            assertEquals(Arrays.asList(TRACE_ID), new ArrayList<>(interceptorTraces));
            HttpURLConnection post = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/orders/proxy-body").openConnection();
            post.setConnectTimeout(3000);
            post.setReadTimeout(5000);
            post.setRequestMethod("POST");
            post.setRequestProperty("traceparent", TRACEPARENT);
            post.setRequestProperty("Content-Type", "application/json");
            post.setDoOutput(true);
            try {
                try (java.io.OutputStream out = post.getOutputStream()) {
                    out.write("{\"value\":\"payload\"}".getBytes(StandardCharsets.UTF_8));
                }
                assertEquals(200, post.getResponseCode());
                try (InputStream in = post.getInputStream()) {
                    assertEquals(TRACE_ID + ":payload", new String(read(in), StandardCharsets.UTF_8));
                }
            } finally {
                post.disconnect();
            }
            get(port, "/orders/pending/explicit-close", TRACEPARENT, 204);
            // Closing a response is not a handler completion. This business
            // future remains outstanding until SDK shutdown.
            assertFalse(OrdersController.PENDING.get("explicit-close").getFuture().isDone());
            await(() -> latestActiveGetRequests() == 1);
            assertFalse(spans().stream().anyMatch(span ->
                    "/orders/pending/explicit-close".equals(attribute(span, "url.path"))));

            // Close a different response after its handler returned. Neither
            // the closed connection nor the still-open connection may finish
            // the observation until its own Future completes.
            try (Socket closing = pendingRequest(port, "close-after-return");
                 Socket live = pendingRequest(port, "still-open")) {
                await(() -> latestActiveGetRequests() == 3);
                HttpResponse response = OrdersController.CLOSE_AFTER_RETURN.getAndSet(null);
                assertNotNull(response);
                response.close();
                closing.setSoTimeout(5000);
                read(closing.getInputStream()); // observe actual connection EOF
                int exports = metrics.size();
                await(() -> metrics.size() >= exports + 2);
                assertEquals(3, latestActiveGetRequests());
                assertFalse(OrdersController.PENDING.get("close-after-return").getFuture().isDone());
                assertFalse(OrdersController.PENDING.get("still-open").getFuture().isDone());
                assertFalse(spans().stream().anyMatch(span ->
                        "GET /orders/pending/{id}".equals(span.getName())));

                OrdersController.PENDING.get("still-open").complete(RestResult.ok("done"));
                live.setSoTimeout(5000);
                assertTrue(readResponse(new BufferedInputStream(live.getInputStream()), 200).contains("done"));
                await(() -> latestActiveGetRequests() == 2);

                // A closed connection can still have a successful handler
                // completion. Only that Future ends this observation.
                OrdersController.PENDING.get("close-after-return").complete();
                await(() -> latestActiveGetRequests() == 1);
                await(() -> spans().stream().anyMatch(span ->
                        "/orders/pending/close-after-return".equals(attribute(span, "url.path"))));
                assertFalse(spans().stream().anyMatch(span ->
                        "/orders/pending/explicit-close".equals(attribute(span, "url.path"))));
            }
            server.shutdown();
            server = null;
            OrdersController.PENDING.get("explicit-close").complete();
            await(() -> spans().size() >= 6 && !metrics.isEmpty());
            assertEquals(6, spans().size());
            assertEquals(6, spans().stream().map(Span::getSpanId).distinct().count());
            Span status = named(spans(), "GET /orders/proxy-status");
            assertEquals("201", attribute(status, "http.response.status_code"));
            assertTrue(status.getEndTimeUnixNano() - status.getStartTimeUnixNano() >= 40_000_000);
            assertEquals(1, histogramCount("/orders/proxy-status", "201"));
            assertEquals(TRACE_ID, hex(named(spans(), "POST /orders/proxy-body").getTraceId()));
            for (String id : Arrays.asList("explicit-close", "close-after-return", "still-open")) {
                List<Span> matching = spans().stream().filter(span ->
                        ("/orders/pending/" + id).equals(attribute(span, "url.path"))).collect(Collectors.toList());
                assertEquals("exactly one span for " + id, 1, matching.size());
                Span span = matching.get(0);
                if ("explicit-close".equals(id)) {
                    assertEquals("204", attribute(span, "http.response.status_code"));
                    assertEquals("server_shutdown", attribute(span, "error.type"));
                } else {
                    assertEquals("200", attribute(span, "http.response.status_code"));
                    assertEquals("", attribute(span, "error.type"));
                }
            }
            assertEquals(0, latestActiveGetRequests());
            assertTrue("receiver errors: " + errors, errors.isEmpty());
        } finally {
            if (server != null) server.shutdown();
            worker.shutdownNow();
            collector.stop(0);
            OrdersController.PENDING.clear();
            OrdersController.CLOSE_AFTER_RETURN.set(null);
            for (int i = 0; i < keys.length; i++) {
                if (before[i] == null) System.clearProperty(keys[i]);
                else System.setProperty(keys[i], before[i]);
            }
        }
    }

    private void verifyConcurrentAndExceptionalRequests() throws Exception {
        final int port = freePort();
        final int total = 30;
        OrdersController.WORKER_ERRORS.clear();
        OrdersController.WORKER_COMPLETIONS.set(0);
        OrdersController.WORKER_SERIALIZATIONS.set(0);
        OrdersController.PENDING.clear();
        HttpServer server = start("prod", port);
        ExecutorService clients = Executors.newFixedThreadPool(10);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> calls = new ArrayList<>();
            for (int i = 1; i <= total; i++) {
                final int id = i;
                calls.add(clients.submit(() -> {
                    start.await();
                    int status = id % 3 == 0 ? 500 : id % 3 == 1 ? 200 : 404;
                    String key = (status == 500 ? "error" : status == 404 ? "missing" : "ok") + id;
                    String trace = String.format("%032x", id);
                    String body = get(port, "/orders/isolated/" + key,
                            "00-" + trace + "-" + String.format("%016x", id) + "-01", status);
                    if (status == 200) {
                        assertAsyncPayload(body, trace, key);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> call : calls) {
                call.get(15, TimeUnit.SECONDS);
            }
            await(() -> OrdersController.WORKER_COMPLETIONS.get() == total);
            assertTrue(OrdersController.WORKER_ERRORS.toString(), OrdersController.WORKER_ERRORS.isEmpty());
            assertTrue("exercise actual cross-thread serialization", OrdersController.WORKER_SERIALIZATIONS.get() > 0);

            assertTrue(get(port, "/orders/immediate", TRACEPARENT, 200).contains("immediate"));
            get(port, "/orders/cancelled", TRACEPARENT, 500);
            get(port, "/orders/serialization-error", TRACEPARENT, 500);
            // Leave an unfinished route on a live connection and race a second
            // request's completion with client disconnection. Shutdown must drain
            // pending observations exactly once; late business completions must not
            // create another span or touch a reused request's observation.
            try (Socket disconnected = pendingRequest(port, "disconnected");
                 Socket unfinished = pendingRequest(port, "unfinished");
                 Socket completed = pendingRequest(port, "completed")) {
                await(() -> latestActiveGetRequests() == 3);
                OrdersController.PENDING.get("completed").complete(RestResult.ok("done"));
                // A peer reset does not complete the handler's Future.
                await(() -> latestActiveGetRequests() == 2);
                disconnected.setSoLinger(true, 0);
                disconnected.close();
                server.shutdown();
                OrdersController.PENDING.get("disconnected").complete();
                OrdersController.PENDING.get("unfinished").complete();
            }
        } finally {
            clients.shutdownNow();
            server.shutdown();
            OrdersController.PENDING.clear();
        }
        await(() -> spans().size() >= total + 6 && !metrics.isEmpty());
        List<Span> spans = spans();
        assertEquals(total + 6, spans.size());
        assertEquals(total + 6, spans.stream().map(Span::getSpanId).distinct().count());
        for (int i = 1; i <= total; i++) {
            final String trace = String.format("%032x", i);
            List<Span> matching = spans.stream().filter(s -> trace.equals(hex(s.getTraceId()))).collect(Collectors.toList());
            assertEquals("exactly one span for " + trace, 1, matching.size());
            Span span = matching.get(0);
            int status = i % 3 == 0 ? 500 : i % 3 == 1 ? 200 : 404;
            assertEquals(String.format("%016x", i), hex(span.getParentSpanId()));
            assertEquals("GET /orders/isolated/{id}", span.getName());
            assertEquals(Integer.toString(status), attribute(span, "http.response.status_code"));
            assertEquals(status == 500 ? Status.StatusCode.STATUS_CODE_ERROR : Status.StatusCode.STATUS_CODE_UNSET,
                    span.getStatus().getCode());
        }
        Span immediate = named(spans, "GET /orders/immediate");
        assertEquals(PARENT_ID, hex(immediate.getParentSpanId()));
        assertEquals("200", attribute(immediate, "http.response.status_code"));
        assertEquals(Status.StatusCode.STATUS_CODE_UNSET, immediate.getStatus().getCode());
        assertEquals(1, histogramCount("/orders/immediate", "200"));
        for (String path : new String[]{"cancelled", "serialization-error"}) {
            Span span = named(spans, "GET /orders/" + path);
            assertEquals("500", attribute(span, "http.response.status_code"));
            assertEquals(Status.StatusCode.STATUS_CODE_ERROR, span.getStatus().getCode());
        }
        List<Span> pending = spans.stream().filter(s -> s.getName().equals("GET /orders/pending/{id}")).collect(Collectors.toList());
        assertEquals(3, pending.size());
        for (Span span : pending) {
            if (attribute(span, "url.path").equals("/orders/pending/completed")) {
                assertEquals("200", attribute(span, "http.response.status_code"));
                assertEquals(Status.StatusCode.STATUS_CODE_UNSET, span.getStatus().getCode());
                continue;
            }
            assertEquals("server_shutdown", attribute(span, "error.type"));
            assertEquals(Status.StatusCode.STATUS_CODE_ERROR, span.getStatus().getCode());
            assertEquals("", attribute(span, "http.response.status_code"));
        }
        for (String status : new String[]{"200", "404", "500"}) {
            assertEquals(total / 3, histogramCount("/orders/isolated/{id}", status));
        }
        assertEquals(2, histogramCount("/orders/pending/{id}", ""));
        assertEquals(1, histogramCount("/orders/pending/{id}", "200"));
        assertEquals("shutdown and late completions must balance active requests", 0, latestActiveGetRequests());
        assertTrue("receiver errors: " + errors, errors.isEmpty());
    }

    private static void assertAsyncPayload(String body, String trace, String id) {
        // The explicitly captured business context must be correct. Serialization
        // itself runs in the thread's original context, which the DTO also checks.
        assertTrue(body, body.contains(trace + ":" + id));
        assertTrue(body, body.contains("\"traceId\":\"" + trace + "\"")
                || body.contains("\"traceId\":\"" + OrdersController.AMBIENT_TRACE_ID + "\""));
    }

    private void verifyGzipProfile() throws Exception {
        traces.clear();
        metrics.clear();
        int port = freePort();
        HttpServer server = start("gzip", port);
        try {
            for (String path : new String[]{"/orders/immediate", "/orders/async/compressed"}) {
                HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
                connection.setConnectTimeout(3000);
                connection.setReadTimeout(5000);
                connection.setRequestProperty("traceparent", TRACEPARENT);
                connection.setRequestProperty("Accept-Encoding", "gzip");
                try {
                    assertEquals(200, connection.getResponseCode());
                    assertEquals("gzip", connection.getHeaderField("Content-Encoding"));
                    try (InputStream in = new GZIPInputStream(connection.getInputStream())) {
                        String body = new String(read(in), StandardCharsets.UTF_8);
                        assertTrue(body, body.contains(path.substring(path.lastIndexOf('/') + 1)));
                    }
                } finally {
                    connection.disconnect();
                }
            }
        } finally {
            server.shutdown();
        }
        assertEquals(2, spans().size());
        for (Span span : spans()) {
            assertEquals(TRACE_ID, hex(span.getTraceId()));
            assertEquals(PARENT_ID, hex(span.getParentSpanId()));
            assertEquals("200", attribute(span, "http.response.status_code"));
        }
        assertEquals(1, histogramCount("/orders/immediate", "200"));
        assertEquals(1, histogramCount("/orders/async/{id}", "200"));
        assertEquals(0, latestActiveGetRequests());
    }

    private static Socket pendingRequest(int port, String id) throws Exception {
        Socket socket = new Socket("127.0.0.1", port);
        try {
            socket.getOutputStream().write(("GET /orders/pending/" + id + " HTTP/1.1\r\nHost: localhost\r\n"
                    + "traceparent: " + TRACEPARENT + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            await(() -> OrdersController.PENDING.containsKey(id));
            return socket;
        } catch (Throwable e) {
            socket.close();
            throw e;
        }
    }

    private void assertGeneratedProfiles() throws IOException {
        Path directory = Paths.get("target/generated-sources/annotations");
        List<Path> sources;
        try (Stream<Path> files = Files.walk(directory)) {
            sources = files.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
        boolean prod = false, dev = false, gzip = false;
        for (Path source : sources) {
            String name = source.getFileName().toString();
            String code = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
            assertFalse(name + " must not use a separate managed Bean API", code.contains("getOrCreateManagedBean"));
            assertFalse(name + " must not use a separate destroy hook", code.contains("addDestroyHook"));
            if (name.contains("Prod")) {
                prod |= code.contains("tech.smartboot.feat.otlp.OtlpRuntime");
                if (name.startsWith("OrdersControllerCloudService")) {
                    assertTrue(code.contains("handler -> featOtlpRuntime.instrument(\"/orders/{id}\", handler)"));
                    assertFalse(code.contains("request.setServerHandler(featOtlpRuntime.instrument("));
                    assertFalse("no per-route RouterHandler wrapper", code.contains("applicationContext.getBean(\"otlpRuntime\")).instrument"));
                }
            }
            if (name.startsWith("FeatApplication") && code.contains("OtlpRuntime.forCloud()")) {
                assertTrue(code.contains("applicationContext.getBean(\"otlpRuntime\")"));
                assertTrue(code.contains("applicationContext.addBean(\"otlpRuntime\", featOtlpRuntime)"));
                assertTrue(code.contains("if (featOtlpRuntime != null) featOtlpRuntime.close()"));
                assertFalse(code.contains("observeHeaderRejections"));
                String start = "if (featOtlpRuntime != null) featOtlpRuntime.start()";
                int methodBean = code.indexOf("public void loadMethodBean(");
                int autowired = code.indexOf("public void autowired(");
                assertTrue(methodBean >= 0 && autowired > methodBean);
                assertTrue(code.substring(methodBean, autowired).contains(start));
                assertEquals("SDK must be started once in generated loadMethodBean", 1,
                        code.split(Pattern.quote(start), -1).length - 1);
            }
            // Every profile must retain the original AsyncResponse and completion
            // call. There is no tracing-specific branch or bridge allocation.
            for (String bridge : new String[]{"bindAsyncCompletion", "featOtlpResponse", "featOtlpSerialized", "featOtlpTraceEnabled"}) {
                assertFalse(name + " contains " + bridge, code.contains(bridge));
            }
            if (name.startsWith("OrdersControllerCloudService")) {
                boolean compressed = name.contains("Gzip");
                gzip |= compressed;
                String call = compressed ? "gzipResponse(rst, ctx, completableFuture, 1);"
                        : "response(rst, ctx, completableFuture);";
                assertEquals(name + " must reuse the existing response for all seven async methods", 7,
                        code.split(Pattern.quote(call), -1).length - 1);
                assertFalse(code.contains("new tech.smartboot.feat.cloud.AsyncResponse"));
                assertFalse(code.contains("new java.util.concurrent.CompletableFuture"));
            }
            if (name.contains("Dev")) {
                dev = true;
                assertFalse(code.contains("tech.smartboot.feat.otlp.OtlpRuntime"));
                assertFalse(code.contains("featOtlpRuntime"));
            }
            if (name.equals("FeatApplication.java") || name.equals("OrdersControllerCloudService.java")) {
                assertFalse(code.contains("tech.smartboot.feat.otlp.OtlpRuntime"));
            }
        }
        assertTrue("enabled profile did not generate OTLP wiring", prod);
        assertTrue("missing disabled profile fixture", dev);
        assertTrue("missing gzip profile fixture", gzip);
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
        return keepAlive(socket, in, path, traceparent, 200);
    }

    private static String keepAlive(Socket socket, InputStream in, String path, String traceparent, int status) throws IOException {
        socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nConnection: keep-alive\r\n"
                + "traceparent: " + traceparent + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
        return readResponse(in, status);
    }

    private static String readResponse(InputStream in, int status) throws IOException {
        String line = line(in);
        assertTrue(line, line.startsWith("HTTP/1.1 " + status + " "));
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
                        metric.getHistogram().getDataPointsList().forEach(point -> {
                            assertEquals(Arrays.asList(0.0001, 0.00025, 0.0005, 0.001, 0.0025, 0.005),
                                    point.getExplicitBoundsList().subList(0, 6));
                            assertEquals("1.1", attribute(point.getAttributesList(), "network.protocol.version"));
                            assertEquals("", attribute(point.getAttributesList(), "url.path"));
                            assertEquals("", attribute(point.getAttributesList(), "url.query"));
                        });
                        points.addAll(metric.getHistogram().getDataPointsList());
                    }
                }))));
        return points.stream()
                .filter(p -> route.equals(attribute(p.getAttributesList(), "http.route"))
                        && status.equals(attribute(p.getAttributesList(), "http.response.status_code")))
                .mapToLong(HistogramDataPoint::getCount).max().orElse(0);
    }

    private long latestActiveGetRequests() {
        NumberDataPoint latest = null;
        for (ExportMetricsServiceRequest request : metrics) {
            for (io.opentelemetry.proto.metrics.v1.ResourceMetrics resource : request.getResourceMetricsList()) {
                for (io.opentelemetry.proto.metrics.v1.ScopeMetrics scope : resource.getScopeMetricsList()) {
                    for (io.opentelemetry.proto.metrics.v1.Metric metric : scope.getMetricsList()) {
                        if (!metric.getName().equals("http.server.active_requests")) continue;
                        assertEquals("{request}", metric.getUnit());
                        assertFalse(metric.getSum().getIsMonotonic());
                        for (NumberDataPoint point : metric.getSum().getDataPointsList()) {
                            assertEquals(2, point.getAttributesCount());
                            assertEquals("http", attribute(point.getAttributesList(), "url.scheme"));
                            assertTrue("active requests must never become negative", point.getAsInt() >= 0);
                            if (!"GET".equals(attribute(point.getAttributesList(), "http.request.method"))) continue;
                            if (latest == null || point.getTimeUnixNano() >= latest.getTimeUnixNano()) {
                                latest = point;
                            }
                        }
                    }
                }
            }
        }
        return latest == null ? -1 : latest.getAsInt();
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
