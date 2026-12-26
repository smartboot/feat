package tech.smartboot.feat.otlp;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongUpDownCounter;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import io.opentelemetry.sdk.common.CompletableResultCode;
import tech.smartboot.feat.core.common.HttpProtocol;
import tech.smartboot.feat.core.common.exception.HttpException;
import tech.smartboot.feat.core.server.HttpRequest;
import tech.smartboot.feat.core.server.HttpResponse;
import tech.smartboot.feat.core.server.impl.HttpEndpoint;
import tech.smartboot.feat.router.Context;
import tech.smartboot.feat.router.RouterHandler;

import java.io.IOException;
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
 * {@code otlpRuntime} Bean. The observation boundary is a Cloud route handler,
 * not the entire network request.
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
    private final Map<HttpRequest, Observation> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean warned = new AtomicBoolean();

    private boolean traces = true;
    private boolean metrics;

    /**
     * Called by generated Cloud code before business postConstruct callbacks.
     * Idempotent while open; configuration is frozen once started.
     */
    public synchronized OtlpRuntime start() {
        if (closed.get()) {
            throw new IllegalStateException("OtlpRuntime has already been closed");
        }
        if (started) {
            return this;
        }
        if (!traces && !metrics) {
            // An enabled build can disable both signals through runtime placeholders.
            // Do not initialize the SDK or allocate a per-route wrapper in that case.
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
                    .setExplicitBucketBoundariesAdvice(Arrays.asList(0.005, 0.01, 0.025, 0.05, 0.075, 0.1,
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

    /**
     * Used by generated routes with a runtime trace switch. Only evaluated when
     * routes are registered, never by looking up the Bean on a request thread.
     */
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
     * Wrap generated finite request/response handlers, once per registered route.
     * Only asynchronous routes need a separate completion future to observe the
     * final result before Core can reset a keep-alive request.
     */
    public RouterHandler instrument(String pattern, boolean asynchronous, RouterHandler handler) {
        checkStarted();
        if (tracer == null && duration == null) {
            return handler;
        }
        final String route = pattern.replaceAll("/:(\\w+)(?=/|$)", "/{$1}");
        return new RouterHandler() {
            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                handler.onHeaderComplete(request);
            }

            @Override
            public void handle(Context context) throws Throwable {
                if (closed.get() || context.Request.getProtocol() == HttpProtocol.HTTP_2) {
                    handler.handle(context);
                    return;
                }
                Observation observation = tryBegin(context, route, false);
                if (observation == null) {
                    handler.handle(context);
                    return;
                }
                try (Scope ignored = tracer == null ? null : observation.context.makeCurrent()) {
                    handler.handle(context);
                } catch (Throwable error) {
                    observation.finish(error, false);
                    throw error;
                }
                observation.finish(null, false);
            }

            @Override
            public void handle(Context context, CompletableFuture<Void> completion) throws Throwable {
                if (closed.get() || context.Request.getProtocol() == HttpProtocol.HTTP_2) {
                    handler.handle(context, completion);
                    return;
                }
                // Generated synchronous routes implement only handle(Context). Preserve
                // RouterHandler's completion contract without allocating a second future
                // or tracking a request that cannot outlive this invocation.
                if (!asynchronous) {
                    try {
                        handle(context);
                    } finally {
                        completion.complete(null);
                    }
                    return;
                }
                Observation observation = tryBegin(context, route, true);
                if (observation == null) {
                    handler.handle(context, completion);
                    return;
                }
                CompletableFuture<Void> observed = new CompletableFuture<>();
                // Register only AFTER the delegate returns normally. Core's default
                // RouterHandler completes its future in finally, even when it throws.
                try (Scope ignored = tracer == null ? null : observation.context.makeCurrent()) {
                    handler.handle(context, observed);
                } catch (Throwable error) {
                    observation.finish(error, false);
                    throw error;
                }
                observed.whenComplete((unused, error) -> {
                    // Capture the route result while the response still belongs to this request.
                    // Never change the framework future's outcome, including disconnect races.
                    try {
                        observation.finish(error, false);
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
                try {
                    handler.onClose(request);
                } finally {
                    Observation observation = pending.get(request);
                    // Response.close() can synchronously close the socket while
                    // the handler is still executing. Only an unexpected disconnect
                    // races the future; an intentional close is observed at completion.
                    if (observation != null && !request.getResponse().isClosed()) {
                        observation.finish(null, true);
                    }
                }
            }
        };
    }

    /**
     * Used only by generated tracing-enabled AsyncResponse routes. Complete the
     * private response future under the request context, so Core/Cloud's
     * synchronous response serialization callbacks see the correct parent.
     * Forward their result only after restoring the completing thread's scope.
     * This does not wrap arbitrary application executors.
     */
    public static <T> void bindAsyncCompletion(CompletableFuture<T> source, CompletableFuture<T> response,
                                               CompletableFuture<Void> serialized, CompletableFuture<Void> completion) {
        io.opentelemetry.context.Context captured = io.opentelemetry.context.Context.current();
        source.whenComplete((result, error) -> {
            try (Scope ignored = captured.makeCurrent()) {
                if (error == null) {
                    response.complete(result);
                } else {
                    response.completeExceptionally(error);
                }
            } catch (RuntimeException | Error failure) {
                serialized.completeExceptionally(failure);
            }
            // Register outside the scope. For an already-completed business
            // future the outer router wrapper also waits until the handler returns.
            serialized.whenComplete((unused, failure) -> {
                if (failure == null) {
                    completion.complete(null);
                } else {
                    completion.completeExceptionally(failure);
                }
            });
        });
    }

    private Observation tryBegin(Context request, String route, boolean asynchronous) {
        try {
            return begin(request, route, asynchronous);
        } catch (RuntimeException error) {
            warn(error);
            return null;
        }
    }

    private Observation begin(Context request, String route, boolean asynchronous) {
        long start = duration == null ? 0 : System.nanoTime();
        String scheme = request.Request.getScheme();
        String protocol = request.Request.getProtocol() == HttpProtocol.HTTP_11 ? "1.1" : "1.0";
        String original = request.Request.getMethod();
        String method = METHODS.contains(original) ? original : "_OTHER";
        io.opentelemetry.context.Context parent = io.opentelemetry.context.Context.root();
        if (tracer != null) {
            parent = sdk.getPropagators().getTextMapPropagator().extract(parent, request.Request, HEADERS);
        }
        Span span = tracer == null ? null : tracer.spanBuilder(("_OTHER".equals(method) ? "HTTP" : method) + " " + route)
                .setSpanKind(SpanKind.SERVER)
                .setParent(parent)
                .setAttribute("http.request.method", method)
                .setAttribute("http.route", route)
                .setAttribute("url.scheme", scheme)
                .setAttribute("url.path", request.Request.getRequestURI())
                .setAttribute("network.protocol.version", protocol)
                .startSpan();
        Observation observation = null;
        try {
            if (span != null && "_OTHER".equals(method) && original != null) {
                span.setAttribute("http.request.method_original", original);
            }
            observation = new Observation(request, route, method, scheme, protocol, span,
                    span == null ? parent : parent.with(span), start, asynchronous);
            // Count before publishing to pending: a disconnect can complete an
            // observation immediately after it becomes visible to another thread.
            observation.incrementActive();
            if (asynchronous) {
                pending.put(request.Request, observation);
                // Close/shutdown may have happened before insertion. Recheck
                // after publishing so a never-completing future cannot leak a span.
                if (closed.get() || (request.Request instanceof HttpEndpoint
                        && ((HttpEndpoint) request.Request).getAioSession().isInvalid()
                        && !((HttpEndpoint) request.Request).getResponse().isClosed())) {
                    observation.finish(null, true);
                    return null;
                }
            }
            return observation;
        } catch (RuntimeException failure) {
            if (observation != null) {
                observation.finish(failure, false);
            } else if (span != null) {
                span.end();
            }
            throw failure;
        }
    }

    private final class Observation {
        private final Context request;
        private final String route;
        private final String protocol;
        private final Attributes activeAttributes;
        private boolean countedActive;
        private final Span span;
        private final io.opentelemetry.context.Context context;
        private final long start;
        private final boolean asynchronous;
        // Accessed under this observation's monitor, only on the asynchronous path.
        private boolean ended;

        private Observation(Context request, String route, String method, String scheme, String protocol, Span span,
                            io.opentelemetry.context.Context context, long start, boolean asynchronous) {
            this.request = request;
            this.route = route;
            this.protocol = protocol;
            this.activeAttributes = activeRequests == null ? null : Attributes.builder()
                    .put("http.request.method", method).put("url.scheme", scheme).build();
            this.span = span;
            this.context = context;
            this.start = start;
            this.asynchronous = asynchronous;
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

        private void finish(Throwable error, boolean disconnected) {
            if (!asynchronous) {
                record(error, disconnected);
                return;
            }
            // A shutdown or disconnect can race the future. Keep the request in
            // pending until recording is complete; shutdown must not close the
            // SDK while a winning completion is still exporting its result.
            synchronized (this) {
                if (ended) {
                    return;
                }
                ended = true;
                try {
                    record(error, disconnected);
                } finally {
                    pending.remove(request.Request, this);
                }
            }
        }

        private void record(Throwable error, boolean disconnected) {
            try {
                HttpResponse response = request.Response;
                boolean committed = response.getOutputStream().isCommitted();
                // Match Core's responseError mapping before it writes the response.
                Throwable cause = error;
                while (cause != null && !(cause instanceof HttpException)
                        && cause.getCause() != null && cause.getCause() != cause) {
                    cause = cause.getCause();
                }
                Integer status = disconnected && !committed ? null
                        : !committed && cause != null
                        ? (cause instanceof HttpException ? ((HttpException) cause).getHttpStatus().value() : 500)
                        : response.getHttpStatus().value();
                String errorType = disconnected ? "connection_closed"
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
                            .put("http.route", route)
                            .put("network.protocol.version", protocol);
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
            pending.values().forEach(observation -> observation.finish(null, true));
            if (duration != null) {
                flushMetrics();
            }
        } finally {
            sdk.close();
        }
    }
}
