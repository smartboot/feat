package tech.smartboot.feat.otlp;

import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.annotation.PostConstruct;
import tech.smartboot.feat.cloud.annotation.PreDestroy;
import tech.smartboot.feat.cloud.annotation.Value;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Optional OpenTelemetry application SDK. Declared as the {@link Bean}-annotated
 * {@code otlpRuntime} bean so the Cloud container creates and destroys it. The
 * observation boundary is a Cloud route handler, not the entire network request.
 */
@Bean("otlpRuntime")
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
    private final Map<HttpRequest, Observation> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean warned = new AtomicBoolean();

    /**
     * Signals selected by {@code feat.observability.otlp.traces} /
     * {@code feat.observability.otlp.metrics} through Feat Cloud's {@code @Value}
     * injection. The generated {@code FeatApplication*} resolves those keys from the
     * merged profile config and calls {@link #setTraces(boolean)} /
     * {@link #setMetrics(boolean)} after construction. Both fields keep their
     * default initial value until the setter runs.
     */
    @Value("${feat.observability.otlp.traces:true}")
    private boolean traces;

    @Value("${feat.observability.otlp.metrics:false}")
    private boolean metrics;

    /**
     * Build the OpenTelemetry SDK for the configured signals. Called by Feat Cloud's
     * container as the bean's {@link PostConstruct} lifecycle callback (after the
     * {@code @Value} setters have run, and before routes are registered). Idempotent:
     * repeated calls return the already created instance, so both container-managed
     * and manual startup paths are safe. All transport and sampling configuration is
     * delegated to the official SDK.
     */
    @PostConstruct
    public synchronized OtlpRuntime start() {
        if (sdk != null) {
            if (closed.get()) {
                throw new IllegalStateException("OtlpRuntime has already been closed");
            }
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
            this.sdk = sdk;
            this.tracer = traces ? sdk.getTracer(SCOPE) : null;
            this.duration = metrics ? sdk.getMeter(SCOPE)
                    .histogramBuilder("http.server.request.duration")
                    .setUnit("s")
                    .setDescription("Duration of Feat Cloud HTTP route handling")
                    .setExplicitBucketBoundariesAdvice(Arrays.asList(0.005, 0.01, 0.025, 0.05, 0.075, 0.1,
                            0.25, 0.5, 0.75, 1.0, 2.5, 5.0, 7.5, 10.0))
                    .build() : null;
        } catch (RuntimeException | Error error) {
            sdk.close();
            throw error;
        }
        return this;
    }

    /**
     * Publish the compile-time-selected signals to the generated setter calls. Kept
     * for callers that build an {@link OtlpRuntime} manually.
     */
    public OtlpRuntime traces(boolean traces) {
        this.traces = traces;
        return this;
    }

    /** @see #traces(boolean) */
    public OtlpRuntime metrics(boolean metrics) {
        this.metrics = metrics;
        return this;
    }

    /** Setter used by the generated {@code @Value} injection. */
    public void setTraces(boolean traces) {
        this.traces = traces;
    }

    /** Setter used by the generated {@code @Value} injection. */
    public void setMetrics(boolean metrics) {
        this.metrics = metrics;
    }

    /**
     * Wrap generated finite request/response handlers, once per registered route.
     * Only asynchronous routes need a separate completion future to observe the
     * final result before Core can reset a keep-alive request.
     */
    public RouterHandler instrument(String pattern, boolean asynchronous, RouterHandler handler) {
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
                .startSpan();
        try {
            if (span != null && request.Request.getProtocol() != null) {
                span.setAttribute("network.protocol.version",
                        request.Request.getProtocol() == HttpProtocol.HTTP_11 ? "1.1" : "1.0");
            }
            if (span != null && "_OTHER".equals(method) && original != null) {
                span.setAttribute("http.request.method_original", original);
            }
            Observation observation = new Observation(request, route, method, scheme, span,
                    span == null ? parent : parent.with(span), start, asynchronous);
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
            if (span != null) {
                span.end();
            }
            throw failure;
        }
    }

    private final class Observation {
        private final Context request;
        private final String route;
        private final String method;
        private final String scheme;
        private final Span span;
        private final io.opentelemetry.context.Context context;
        private final long start;
        private final boolean asynchronous;
        // Accessed under this observation's monitor, only on the asynchronous path.
        private boolean ended;

        private Observation(Context request, String route, String method, String scheme, Span span,
                            io.opentelemetry.context.Context context, long start, boolean asynchronous) {
            this.request = request;
            this.route = route;
            this.method = method;
            this.scheme = scheme;
            this.span = span;
            this.context = context;
            this.start = start;
            this.asynchronous = asynchronous;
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
                    AttributesBuilder attributes = Attributes.builder()
                            .put("http.request.method", method)
                            .put("http.route", route)
                            .put("url.scheme", scheme);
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

    @Override
    @PreDestroy
    public void close() {
        if (closed.compareAndSet(false, true)) {
            pending.values().forEach(observation -> observation.finish(null, true));
            sdk.close();
        }
    }
}
