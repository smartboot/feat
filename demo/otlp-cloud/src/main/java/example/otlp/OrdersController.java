package example.otlp;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import tech.smartboot.feat.cloud.AsyncResponse;
import tech.smartboot.feat.cloud.RestResult;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.PathParam;
import tech.smartboot.feat.cloud.annotation.Param;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.RequestMethod;
import tech.smartboot.feat.core.common.HttpStatus;
import tech.smartboot.feat.core.common.exception.HttpException;
import tech.smartboot.feat.core.server.HttpResponse;

import tech.smartboot.feat.router.RouterHandler;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Controller("orders")
public class OrdersController {
    static final ConcurrentLinkedQueue<String> WORKER_ERRORS = new ConcurrentLinkedQueue<>();
    static final AtomicInteger WORKER_COMPLETIONS = new AtomicInteger();
    static final AtomicInteger WORKER_SERIALIZATIONS = new AtomicInteger();
    static final String AMBIENT_TRACE_ID = "11111111111111111111111111111111";
    static final ConcurrentHashMap<String, AsyncResponse> PENDING = new ConcurrentHashMap<>();
    static final AtomicReference<HttpResponse> CLOSE_AFTER_RETURN = new AtomicReference<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "otlp-isolation-worker");
        thread.setDaemon(true);
        return thread;
    });
    private static final SpanContext SENTINEL = SpanContext.create(
            AMBIENT_TRACE_ID, "2222222222222222",
            TraceFlags.getSampled(), TraceState.getDefault());

    @RequestMapping(value = "/isolated/{id}", method = RequestMethod.GET)
    public AsyncResponse isolated(@PathParam("id") String id) {
        AsyncResponse response = new AsyncResponse();
        Context captured = Context.current();
        SpanContext expected = Span.current().getSpanContext();
        WORKER.execute(() -> {
            // Reuse the same worker for all requests and deliberately install an
            // unrelated ambient context. Completion must not replace it.
            check(!Span.current().getSpanContext().isValid(), "worker leaked context before " + id);
            try (Scope ignored = Context.root().with(Span.wrap(SENTINEL)).makeCurrent()) {
                String result;
                try (Scope business = captured.makeCurrent()) {
                    check(expected.equals(Span.current().getSpanContext()), "captured context mismatch " + id);
                    result = Span.current().getSpanContext().getTraceId() + ":" + id;
                }
                check(SENTINEL.equals(Span.current().getSpanContext()), "business scope not restored " + id);
                // Ensure the completion normally runs after the generated handler returns.
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (id.startsWith("missing")) {
                    response.getFuture().completeExceptionally(new CompletionException(new HttpException(HttpStatus.NOT_FOUND)));
                } else if (id.startsWith("error")) {
                    if (Integer.parseInt(id.substring("error".length())) % 2 == 0) {
                        response.complete(RestResult.ok(new BrokenPayload(expected.getTraceId())));
                    } else {
                        response.getFuture().completeExceptionally(new CompletionException(new IllegalStateException("test error")));
                    }
                } else {
                    response.complete(RestResult.ok(new ScopedPayload(result, expected.getTraceId())));
                }
                check(SENTINEL.equals(Span.current().getSpanContext()), "completion changed worker context " + id);
            } finally {
                check(!Span.current().getSpanContext().isValid(), "worker leaked context after " + id);
                WORKER_COMPLETIONS.incrementAndGet();
            }
        });
        return response;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            WORKER_ERRORS.add(message);
        }
    }

    @RequestMapping(value = "/immediate", method = RequestMethod.GET)
    public AsyncResponse immediate() {
        return new AsyncResponse().complete(RestResult.ok("immediate"));
    }

    @RequestMapping(value = "/cancelled", method = RequestMethod.GET)
    public AsyncResponse cancelled() {
        AsyncResponse response = new AsyncResponse();
        response.getFuture().cancel(false);
        return response;
    }

    @RequestMapping(value = "/serialization-error", method = RequestMethod.GET)
    public AsyncResponse serializationError() {
        return new AsyncResponse().complete(RestResult.ok(new BrokenPayload()));
    }

    public static class ScopedPayload {
        private final String value;
        private final String requestTrace;

        public ScopedPayload(String value, String requestTrace) {
            this.value = value;
            this.requestTrace = requestTrace;
        }

        public String getValue() {
            return value;
        }

        // Serialized on the worker or (if complete before registration) the
        // request thread. OTLP must not install a request scope on the worker.
        public String getTraceId() {
            return checkSerializationContext(requestTrace);
        }
    }

    public static class BrokenPayload {
        private final String expectedTrace;

        public BrokenPayload() {
            this(null);
        }

        public BrokenPayload(String expectedTrace) {
            this.expectedTrace = expectedTrace;
        }

        public String getValue() {
            if (expectedTrace != null) {
                checkSerializationContext(expectedTrace);
            }
            throw new IllegalStateException("test serialization error");
        }
    }

    private static String checkSerializationContext(String requestTrace) {
        String current = Span.current().getSpanContext().getTraceId();
        if ("otlp-isolation-worker".equals(Thread.currentThread().getName())) {
            WORKER_SERIALIZATIONS.incrementAndGet();
            check(AMBIENT_TRACE_ID.equals(current), "serialization replaced the worker's ambient context");
        } else {
            check(requestTrace.equals(current), "inline serialization lost the request context");
        }
        return current;
    }

    @RequestMapping(value = "/pending/{id}", method = RequestMethod.GET)
    public AsyncResponse pending(@PathParam("id") String id, HttpResponse httpResponse) {
        AsyncResponse response = new AsyncResponse();
        if ("close-after-return".equals(id)) {
            CLOSE_AFTER_RETURN.set(httpResponse);
        }
        PENDING.put(id, response);
        if ("explicit-close".equals(id)) {
            httpResponse.setHttpStatus(HttpStatus.NO_CONTENT);
            httpResponse.close();
        }
        return response;
    }

    @RequestMapping(value = "/proxy-status", method = RequestMethod.GET)
    public String proxyStatus(HttpResponse response) {
        response.setHttpStatus(HttpStatus.CREATED);
        return Span.current().getSpanContext().getTraceId();
    }

    @RequestMapping(value = "/proxy-body", method = RequestMethod.POST)
    public String proxyBody(@Param("value") String value) {
        return Span.current().getSpanContext().getTraceId() + ":" + value;
    }

    // RouterHandler factories deliberately have no instrumentation. This observes
    // whether a preceding generated route actually restored the AIO thread scope.
    @RequestMapping(value = "/untraced", method = RequestMethod.GET)
    public RouterHandler untraced() {
        return ctx -> {
            byte[] result = Span.current().getSpanContext().getTraceId().getBytes(StandardCharsets.US_ASCII);
            ctx.Response.setContentLength(result.length);
            ctx.Response.write(result);
        };
    }

    @RequestMapping(value = "/{id}", method = RequestMethod.GET)
    public String order(@PathParam("id") String id) {
        return Span.current().getSpanContext().getTraceId() + ":" + id;
    }

    @RequestMapping(value = "/async/{id}", method = RequestMethod.GET)
    public AsyncResponse async(@PathParam("id") String id) {
        AsyncResponse response = new AsyncResponse();
        CompletableFuture.runAsync(() -> {
            delay();
            response.complete(RestResult.ok(id));
        });
        return response;
    }

    @RequestMapping(value = "/async-error", method = RequestMethod.GET)
    public AsyncResponse asyncError() {
        AsyncResponse response = new AsyncResponse();
        CompletableFuture.runAsync(() -> {
            delay();
            response.getFuture().completeExceptionally(new IllegalStateException("test error"));
        });
        return response;
    }

    private static void delay() {
        try {
            Thread.sleep(80);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @RequestMapping(value = "/error", method = RequestMethod.GET)
    public String error() {
        throw new IllegalStateException("test error");
    }

    @RequestMapping(value = "/missing", method = RequestMethod.GET)
    public String missing() {
        throw new HttpException(HttpStatus.NOT_FOUND);
    }
}
