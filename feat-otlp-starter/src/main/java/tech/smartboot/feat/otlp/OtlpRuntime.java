package tech.smartboot.feat.otlp;

import io.github.smartboot.socket.Plugin;
import io.github.smartboot.socket.transport.AioSession;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongUpDownCounter;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import io.opentelemetry.sdk.common.CompletableResultCode;
import tech.smartboot.feat.core.common.DecodeContext;
import tech.smartboot.feat.core.common.HttpProtocol;
import tech.smartboot.feat.core.common.exception.HttpException;
import tech.smartboot.feat.core.server.HttpHandler;
import tech.smartboot.feat.core.server.HttpRequest;
import tech.smartboot.feat.core.server.HttpResponse;
import tech.smartboot.feat.core.server.ServerOptions;
import tech.smartboot.feat.core.server.impl.HttpEndpoint;

import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Optional application-owned SDK. Generated Cloud services manage this as the
 * {@code otlpRuntime} Bean. Observations cover Cloud route handling or
 * header-phase rejection, not the entire network request.
 */
public final class OtlpRuntime implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(OtlpRuntime.class.getName());
    private static final String SCOPE = "tech.smartboot.feat.cloud";
    private static final Set<String> METHODS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE", "CONNECT")));
    private static final TextMapGetter<HttpRequest> HEADERS = new TextMapGetter<HttpRequest>() {
        @Override
        public Iterable<String> keys(HttpRequest carrier) {
            return carrier.getHeaderNames();
        }

        @Override
        public String get(HttpRequest carrier, String key) {
            return carrier == null ? null : carrier.getHeader(key);
        }
    };

    private OpenTelemetrySdk sdk;
    private Tracer tracer;
    private DoubleHistogram duration;
    private LongUpDownCounter activeRequests;
    // Publish fully initialized instrumentation to request and business threads.
    private volatile boolean started;
    // Only unfinished handler completions are retained for SDK shutdown.
    private final Set<Observation> pending = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean warned = new AtomicBoolean();

    private final boolean cloudOwned;
    private boolean traces;
    private boolean metrics;

    public OtlpRuntime() {
        this(false);
    }

    private OtlpRuntime(boolean cloudOwned) {
        this.cloudOwned = cloudOwned;
        traces = !cloudOwned;
    }

    /** Internal factory for the generated Cloud service, with both signals initially off. */
    public static OtlpRuntime forCloud() {
        return new OtlpRuntime(true);
    }

    /**
     * Called by generated Cloud code after all modules load their Beans, before dependency injection.
     * Idempotent while open; configuration is frozen once started.
     */
    public synchronized OtlpRuntime start() {
        if (closed.get()) {
            throw new IllegalStateException("OtlpRuntime has already been closed");
        }
        if (started) {
            return this;
        }
        if ((!traces && !metrics) || Boolean.parseBoolean(
                System.getProperty("otel.sdk.disabled", System.getenv("OTEL_SDK_DISABLED")))) {
            // Both runtime signals off or the standard SDK disable switch: keep the original routes.
            started = true;
            return this;
        }
        OpenTelemetrySdk sdk = AutoConfiguredOpenTelemetrySdk.builder()
                .disableShutdownHook()
                .addPropertiesSupplier(() -> {
                    Map<String, String> defaults = new HashMap<>();
                    defaults.put("otel.exporter.otlp.protocol", "http/protobuf");
                    defaults.put("otel.propagators", "tracecontext");
                    return defaults;
                })
                .addPropertiesCustomizer(config -> {
                    Map<String, String> overrides = new HashMap<>();
                    if (!traces) {
                        overrides.put("otel.traces.exporter", "none");
                        overrides.put("otel.traces.sampler", "always_off");
                    }
                    if (!metrics) {
                        overrides.put("otel.metrics.exporter", "none");
                    }
                    overrides.put("otel.logs.exporter", "none");
                    return overrides;
                })
                .build().getOpenTelemetrySdk();
        try {
            Tracer tracer = traces ? sdk.getTracer(SCOPE) : null;
            Meter meter = metrics ? sdk.getMeter(SCOPE) : null;
            DoubleHistogram duration = meter == null ? null : meter.histogramBuilder("http.server.request.duration")
                    .setUnit("s")
                    .setDescription("Duration of Feat Cloud HTTP route handling")
                    .setExplicitBucketBoundariesAdvice(Arrays.asList(0.0001, 0.00025, 0.0005, 0.001, 0.0025,
                            0.005, 0.01, 0.025, 0.05, 0.075, 0.1,
                            0.25, 0.5, 0.75, 1.0, 2.5, 5.0, 7.5, 10.0))
                    .build();
            LongUpDownCounter activeRequests = meter == null ? null : meter.upDownCounterBuilder("http.server.active_requests")
                    .setUnit("{request}")
                    .setDescription("Number of active Feat Cloud HTTP route handlers")
                    .build();
            this.sdk = sdk;
            this.tracer = tracer;
            this.duration = duration;
            this.activeRequests = activeRequests;
            started = true;
        } catch (RuntimeException | Error error) {
            try {
                sdk.close();
            } catch (RuntimeException | Error closeError) {
                error.addSuppressed(closeError);
            }
            throw error;
        }
        return this;
    }

    /** Configure the signal before starting. */
    public OtlpRuntime traces(boolean traces) {
        setTraces(traces);
        return this;
    }

    /** @see #traces(boolean) */
    public OtlpRuntime metrics(boolean metrics) {
        setMetrics(metrics);
        return this;
    }

    public synchronized void setTraces(boolean traces) {
        checkConfigurable();
        this.traces = traces;
    }

    public synchronized void setMetrics(boolean metrics) {
        checkConfigurable();
        this.metrics = metrics;
    }

    /** Merge enabled signals from independently generated modules before application startup. */
    public synchronized void enableSignals(boolean traces, boolean metrics) {
        // Do not adopt a user-supplied Bean and silently take ownership of its SDK.
        if (!cloudOwned) {
            throw new IllegalStateException("duplicated name[otlpRuntime] for external Bean");
        }
        checkConfigurable();
        this.traces |= traces;
        this.metrics |= metrics;
    }

    private void checkConfigurable() {
        if (started || closed.get()) {
            throw new IllegalStateException("OtlpRuntime configuration is frozen after start or close");
        }
    }

    private void checkStarted() {
        if (!started || closed.get()) {
            throw new IllegalStateException("OtlpRuntime is not running");
        }
    }

    /** Whether the running Bean has tracing enabled. */
    public boolean isTracingEnabled() {
        checkStarted();
        return tracer != null;
    }

    /** Application tracer with the default instrumentation scope. */
    public Tracer getTracer() {
        return getTracer(SCOPE);
    }

    /** Application tracer; disabled tracing returns the official API no-op. */
    public Tracer getTracer(String scope) {
        checkStarted();
        return tracer == null ? OpenTelemetry.noop().getTracer(scope) : sdk.getTracer(scope);
    }

    /** Application meter; disabled metrics returns the official API no-op. */
    public Meter getMeter(String scope) {
        checkStarted();
        return duration == null ? OpenTelemetry.noop().getMeter(scope) : sdk.getMeter(scope);
    }

    /**
     * Decorate the actual HTTP handler selected by Router.onHeaderComplete.
     * Generated routes supply a normalized route template and install the proxy
     * on the matched endpoint. Observations are local to each handler invocation.
     * Disabled signals preserve the original handler and do not allocate a proxy.
     */
    public HttpHandler instrument(String route, HttpHandler handler) {
        if (!started || closed.get() || (tracer == null && duration == null) || handler instanceof OtlpHttpHandler) {
            return handler;
        }
        return new OtlpHttpHandler(route, handler);
    }

    /**
     * Install once per application, before Router's HEAD interceptors run.
     * Unlike the generated route proxy, this only observes requests terminated
     * during the header callback, where the route template may be unavailable.
     */
    public void observeHeaderRejections(ServerOptions options, HttpHandler router) {
        if (!started || closed.get() || (tracer == null && duration == null)) {
            return;
        }
        HttpHandler headerHandler = new OtlpHttpHandler(null, router);
        options.addPlugin(new Plugin<HttpEndpoint>() {
            @Override
            public boolean preProcess(AioSession session, HttpEndpoint request) {
                if (!closed.get() && request.getProtocol() != HttpProtocol.HTTP_2
                        && request.getDecodeContext().getState() == DecodeContext.STATE_HEADER_CALLBACK) {
                    HttpHandler selected = request.getServerHandler();
                    if (!(selected instanceof OtlpHttpHandler)) {
                        request.setServerHandler(selected == null ? headerHandler : new OtlpHttpHandler(null, selected));
                    }
                }
                return true;
            }
        });
    }

    private final class OtlpHttpHandler implements HttpHandler {
        private final String route;
        private final HttpHandler handler;

        private OtlpHttpHandler(String route, HttpHandler handler) {
            this.route = route;
            this.handler = handler;
        }

        @Override
        public void onHeaderComplete(HttpEndpoint request) throws IOException {
            if (route != null) {
                handler.onHeaderComplete(request);
                return;
            }
            // Router replaces the endpoint handler with the actual match. Restore
            // the original first, so cached handlers and generated proxies work too.
            request.setServerHandler(handler);
            long start = System.nanoTime();
            try {
                handler.onHeaderComplete(request);
            } catch (IOException | RuntimeException | Error error) {
                finishHeader(request, start, error);
                throw error;
            }
            if (request.getResponse().isClosed() || request.getResponse().getOutputStream().isCommitted()) {
                finishHeader(request, start, null);
            }
        }

        private void finishHeader(HttpEndpoint request, long start, Throwable error) {
            // A generated handler may already have installed its route proxy.
            // A committed response can still reach handle(); do not observe twice.
            HttpHandler selected = request.getServerHandler();
            String matchedRoute = null;
            if (selected instanceof OtlpHttpHandler) {
                OtlpHttpHandler proxy = (OtlpHttpHandler) selected;
                matchedRoute = proxy.route;
                request.setServerHandler(proxy.handler);
            }
            if (closed.get()) {
                return;
            }
            Observation observation = tryBegin(request, matchedRoute, start);
            if (observation != null) {
                // Core closes the connection on a header exception; it does not
                // generate the HTTP error response used for body-stage exceptions.
                observation.finish(error, error == null ? null : error.getClass().getName());
            }
        }

        @Override
        public void handle(HttpRequest request) throws Throwable {
            handler.handle(request);
        }

        @Override
        public void handle(HttpRequest request, CompletableFuture<Void> completion) throws Throwable {
            if (route == null || closed.get() || request.getProtocol() == HttpProtocol.HTTP_2) {
                handler.handle(request, completion);
                return;
            }
            Observation observation = tryBegin(request, route, 0);
            if (observation == null) {
                handler.handle(request, completion);
                return;
            }
            // The actual HttpHandler (including interceptors) may complete later,
            // even for a synchronous Controller. One proxy completion ensures
            // recording happens before Core can reset or reuse the endpoint.
            CompletableFuture<Void> observed = new CompletableFuture<>();
            try (Scope ignored = tracer == null ? null : observation.context.makeCurrent()) {
                handler.handle(request, observed);
            } catch (Throwable error) {
                // A default synchronous handler completes its Future in finally
                // even when it throws; observe the thrown error instead.
                observation.finish(error, null);
                throw error;
            }

            // Synchronous and already-completed successful responses need no
            // additional completion callback/dependent Future or pending entry.
            if (observed.isDone() && !observed.isCompletedExceptionally()) {
                try {
                    observation.finish(null, null);
                } finally {
                    completion.complete(null);
                }
                return;
            }

            // The observation follows handler completion, not the socket lifetime.
            // Retain only unfinished completions for SDK shutdown.
            if (!observed.isDone()) {
                observation.tracked = true;
                pending.add(observation);
                if (closed.get()) {
                    observation.finish(null, "server_shutdown");
                }
            }
            observed.whenComplete((unused, error) -> {
                try {
                    observation.finish(error, null);
                } finally {
                    if (error == null) {
                        completion.complete(null);
                    } else {
                        completion.completeExceptionally(error);
                    }
                }
            });
        }

        @Override
        public void onClose(HttpEndpoint request) {
            handler.onClose(request);
        }
    }

    private Observation tryBegin(HttpRequest request, String route, long headerStart) {
        try {
            return begin(request, route, headerStart);
        } catch (RuntimeException error) {
            warn(error);
            return null;
        }
    }

    private Observation begin(HttpRequest request, String route, long headerStart) {
        long start = headerStart != 0 ? headerStart : duration == null ? 0 : System.nanoTime();
        String scheme = request.getScheme();
        String protocol = request.getProtocol() == HttpProtocol.HTTP_11 ? "1.1" : "1.0";
        String original = request.getMethod();
        String method = METHODS.contains(original) ? original : "_OTHER";
        io.opentelemetry.context.Context parent = io.opentelemetry.context.Context.root();
        if (tracer != null) {
            parent = sdk.getPropagators().getTextMapPropagator().extract(parent, request, HEADERS);
        }
        Span span = null;
        if (tracer != null) {
            String name = "_OTHER".equals(method) ? "HTTP" : method;
            SpanBuilder builder = tracer.spanBuilder(route == null ? name : name + " " + route)
                    .setSpanKind(SpanKind.SERVER)
                    .setParent(parent)
                    .setAttribute("http.request.method", method)
                    .setAttribute("url.scheme", scheme)
                    .setAttribute("url.path", request.getRequestURI())
                    .setAttribute("network.protocol.version", protocol);
            if (route != null) {
                builder.setAttribute("http.route", route);
            }
            if (headerStart != 0) {
                // Retrospective header span: only rejected requests export one;
                // preserve the actual header duration without touching normal routes.
                builder.setStartTimestamp(Instant.now().minusNanos(System.nanoTime() - headerStart));
            }
            span = builder.startSpan();
        }
        Observation observation = null;
        try {
            if (span != null && "_OTHER".equals(method) && original != null) {
                span.setAttribute("http.request.method_original", original);
            }
            observation = new Observation(request, route, method, scheme, protocol, span,
                    span == null ? parent : parent.with(span), start);
            observation.incrementActive();
            return observation;
        } catch (RuntimeException failure) {
            if (observation != null) {
                observation.finish(failure, null);
            } else if (span != null) {
                span.end();
            }
            throw failure;
        }
    }

    private final class Observation {
        private final HttpRequest request;
        private final String route;
        private final String protocol;
        private final Attributes activeAttributes;
        private boolean countedActive;
        // Set before publishing to pending, so synchronous requests need no set access.
        private boolean tracked;
        private final Span span;
        private final io.opentelemetry.context.Context context;
        private final long start;
        // Future completion and SDK shutdown may race.
        private boolean ended;

        private Observation(HttpRequest request, String route, String method, String scheme, String protocol, Span span,
                            io.opentelemetry.context.Context context, long start) {
            this.request = request;
            this.route = route;
            this.protocol = protocol;
            this.activeAttributes = activeRequests == null ? null : Attributes.builder()
                    .put("http.request.method", method).put("url.scheme", scheme).build();
            this.span = span;
            this.context = context;
            this.start = start;
        }

        private void incrementActive() {
            if (activeAttributes != null) {
                try {
                    activeRequests.add(1, activeAttributes, context);
                    countedActive = true;
                } catch (RuntimeException failure) {
                    warn(failure);
                }
            }
        }

        private void finish(Throwable error, String abortReason) {
            // Shutdown can race the future. Keep the observation in pending
            // until recording is complete; shutdown must not close the
            // SDK while a winning completion is still exporting its result.
            synchronized (this) {
                if (ended) {
                    return;
                }
                ended = true;
                try {
                    record(error, abortReason);
                } finally {
                    if (tracked) {
                        pending.remove(this);
                    }
                }
            }
        }

        private void record(Throwable error, String abortReason) {
            try {
                HttpResponse response = request.getResponse();
                boolean committed = response.getOutputStream().isCommitted();
                // Match Core's responseError mapping before it writes the response.
                Throwable cause = error;
                while (cause != null && !(cause instanceof HttpException)
                        && cause.getCause() != null && cause.getCause() != cause) {
                    cause = cause.getCause();
                }
                Integer status = abortReason != null && !committed ? null
                        : !committed && cause != null
                        ? (cause instanceof HttpException ? ((HttpException) cause).getHttpStatus().value() : 500)
                        : response.getHttpStatus().value();
                String errorType = abortReason != null ? abortReason
                        : cause != null && !(cause instanceof HttpException) ? cause.getClass().getName()
                        : status != null && status >= 500 ? status.toString() : null;
                if (span != null) {
                    if (status != null) {
                        span.setAttribute("http.response.status_code", status.longValue());
                    }
                    if (errorType != null) {
                        span.setAttribute("error.type", errorType);
                        span.setStatus(StatusCode.ERROR);
                    }
                }
                if (duration != null) {
                    AttributesBuilder attributes = Attributes.builder().putAll(activeAttributes)
                            .put("network.protocol.version", protocol);
                    if (route != null) {
                        attributes.put("http.route", route);
                    }
                    if (status != null) {
                        attributes.put("http.response.status_code", status.longValue());
                    }
                    if (errorType != null) {
                        attributes.put("error.type", errorType);
                    }
                    duration.record((System.nanoTime() - start) / 1_000_000_000.0, attributes.build(), context);
                }
            } catch (RuntimeException failure) {
                warn(failure);
            } finally {
                if (countedActive) {
                    try {
                        activeRequests.add(-1, activeAttributes, context);
                    } catch (RuntimeException failure) {
                        warn(failure);
                    }
                }
                if (span != null) {
                    try {
                        span.end();
                    } catch (RuntimeException failure) {
                        warn(failure);
                    }
                }
            }
        }
    }

    private void warn(RuntimeException failure) {
        if (warned.compareAndSet(false, true)) {
            LOGGER.log(Level.WARNING, "Unable to record Feat Cloud HTTP observation (further failures suppressed)", failure);
        }
    }

    /**
     * The OTLP metric reader can reject a final collection while a periodic
     * export is in flight. After recording pending requests, try an explicit
     * bounded flush before shutting down the SDK. Delivery is still best effort.
     */
    private void flushMetrics() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!Thread.currentThread().isInterrupted()) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                break;
            }
            CompletableResultCode result = sdk.getSdkMeterProvider().forceFlush();
            result.join(remaining, TimeUnit.NANOSECONDS);
            if (result.isSuccess()) {
                return;
            }
            if (!result.isDone()) {
                break;
            }
            remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                break;
            }
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(25)));
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        LOGGER.warning("OTLP metric flush did not complete before SDK shutdown");
    }

    @Override
    public synchronized void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        // Startup may have failed before an SDK was created (or both signals are off).
        if (sdk == null) {
            return;
        }
        try {
            pending.forEach(observation -> observation.finish(null, "server_shutdown"));
            if (duration != null) {
                flushMetrics();
            }
        } finally {
            sdk.close();
        }
    }
}
