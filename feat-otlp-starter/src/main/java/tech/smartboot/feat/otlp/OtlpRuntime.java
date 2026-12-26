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
 * Optional application-owned SDK. Generated Cloud services install this only for an enabled profile.
 * The observation boundary is a Cloud route handler, not the entire network request.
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

    private final OpenTelemetrySdk sdk;
    private final Tracer tracer;
    private final DoubleHistogram duration;
    private final Map<HttpRequest, Observation> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean warned = new AtomicBoolean();

    /**
     * Initialize only the compile-time-selected signals. All transport and sampling
     * configuration is delegated to the official SDK.
     */
    public static OtlpRuntime start(boolean traces, boolean metrics) {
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
            return new OtlpRuntime(sdk, traces, metrics);
        } catch (RuntimeException | Error error) {
            sdk.close();
            throw error;
        }
    }

    OtlpRuntime(OpenTelemetrySdk sdk, boolean traces, boolean metrics) {
        this.sdk = sdk;
        this.tracer = traces ? sdk.getTracer(SCOPE) : null;
        this.duration = metrics ? sdk.getMeter(SCOPE)
                .histogramBuilder("http.server.request.duration")
                .setUnit("s")
                .setDescription("Duration of Feat Cloud HTTP route handling")
                .setExplicitBucketBoundariesAdvice(Arrays.asList(0.005, 0.01, 0.025, 0.05, 0.075, 0.1,
                        0.25, 0.5, 0.75, 1.0, 2.5, 5.0, 7.5, 10.0))
                .build() : null;
    }

    /**
     * Wrap generated finite request/response handlers, once per registered route.
     * A separate completion future allows us to observe the final route result
     * before Core is notified and can reset a keep-alive request.
     */
    public RouterHandler instrument(String pattern, RouterHandler handler) {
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
                Observation observation = tryBegin(context, route);
                if (observation == null) {
                    handler.handle(context);
                    return;
                }
                try (Scope ignored = observation.context.makeCurrent()) {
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
                Observation observation = tryBegin(context, route);
                if (observation == null) {
                    handler.handle(context, completion);
                    return;
                }
                CompletableFuture<Void> observed = new CompletableFuture<>();
                // Register only AFTER the delegate returns normally. Core's default
                // RouterHandler completes its future in finally, even when it throws.
                try (Scope ignored = observation.context.makeCurrent()) {
                    handler.handle(context, observed);
                } catch (Throwable error) {
                    observation.finish(error, false);
                    throw error;
                }
                observed.whenComplete((unused, error) -> {
                    // Capture the route result while the response still belongs to this request.
                    // Never change the framework future's outcome, including disconnect races.
                    observation.finish(error, false);
                    if (error == null) {
                        completion.complete(null);
                    } else {
                        completion.completeExceptionally(error);
                    }
                });
            }

            @Override
            public void onClose(HttpEndpoint request) {
                try {
                    handler.onClose(request);
                } finally {
                    Observation observation = pending.get(request);
                    if (observation != null) {
                        observation.finish(null, !request.getResponse().isClosed());
                    }
                }
            }
        };
    }

    private Observation tryBegin(Context request, String route) {
        try {
            return begin(request, route);
        } catch (RuntimeException error) {
            warn(error);
            return null;
        }
    }

    private Observation begin(Context request, String route) {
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
                .setAttribute("url.scheme", request.Request.getScheme())
                .startSpan();
        if (span != null && request.Request.getProtocol() != null) {
            span.setAttribute("network.protocol.version", request.Request.getProtocol().getProtocol().replace("HTTP/", ""));
        }
        if (span != null && "_OTHER".equals(method) && original != null) {
            span.setAttribute("http.request.method_original", original);
        }
        Observation observation = new Observation(request, route, method, span, span == null ? parent : parent.with(span));
        pending.put(request.Request, observation);
        return observation;
    }

    private final class Observation {
        private final Context request;
        private final String route;
        private final String method;
        private final Span span;
        private final io.opentelemetry.context.Context context;
        private final long start = duration == null ? 0 : System.nanoTime();
        private final AtomicBoolean ended = new AtomicBoolean();

        private Observation(Context request, String route, String method, Span span,
                            io.opentelemetry.context.Context context) {
            this.request = request;
            this.route = route;
            this.method = method;
            this.span = span;
            this.context = context;
        }

        private boolean finish(Throwable error, boolean disconnected) {
            if (!ended.compareAndSet(false, true)) {
                return false;
            }
            pending.remove(request.Request, this);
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
                            .put("url.scheme", request.Request.getScheme());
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
            return true;
        }
    }

    private void warn(RuntimeException failure) {
        if (warned.compareAndSet(false, true)) {
            LOGGER.log(Level.WARNING, "Unable to record Feat Cloud HTTP observation (further failures suppressed)", failure);
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            pending.values().forEach(observation -> observation.finish(null, true));
            sdk.close();
        }
    }
}
