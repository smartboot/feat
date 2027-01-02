package tech.smartboot.feat.otlp;

import io.github.smartboot.socket.timer.HashedWheelTimer;
import io.github.smartboot.socket.timer.TimerTask;
import io.opentelemetry.exporter.internal.http.HttpSender;
import io.opentelemetry.exporter.internal.http.HttpSenderConfig;
import io.opentelemetry.exporter.internal.http.HttpSenderProvider;
import io.opentelemetry.exporter.internal.marshal.Marshaler;
import io.opentelemetry.sdk.common.CompletableResultCode;
import tech.smartboot.feat.Feat;
import tech.smartboot.feat.core.client.HttpClient;
import tech.smartboot.feat.core.client.HttpPost;
import tech.smartboot.feat.core.client.HttpResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Experimental HTTP transport for the OpenTelemetry 1.49 internal Sender SPI.
 *
 * <p>Not registered automatically: the starter continues to use the official
 * sender. To experiment in an application, exclude the official sender and
 * register this class in
 * {@code META-INF/services/io.opentelemetry.exporter.internal.http.HttpSenderProvider}.
 * This is only for plain HTTP/Protobuf without compression, retry or proxy;
 * it does not provide gRPC or TLS. The internal SPI may change across SDK versions.
 * Response completion is asynchronous and uses the existing smart-socket timer
 * for the deadline, without an additional executor. Connection acquisition and
 * body writes themselves may still block.
 */
public final class FeatHttpSenderProvider implements HttpSenderProvider {
    @Override
    public HttpSender createSender(HttpSenderConfig config) {
        if (!config.getEndpoint().startsWith("http://") || config.getExportAsJson()
                || config.getCompressor() != null || config.getRetryPolicy() != null
                || config.getProxyOptions() != null) {
            throw new IllegalArgumentException("Benchmark requires plain HTTP/Protobuf without compression, retry or proxy");
        }
        HttpClient client = Feat.httpClient(config.getEndpoint(), options -> options
                .connectTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(
                        Math.min(config.getConnectTimeoutNanos(), config.getTimeoutNanos()))))
                .idleTimeout(30000).maxConnections(2));
        return new HttpSender() {
            @Override
            public void send(Marshaler marshaler, int contentLength, Consumer<Response> onResponse,
                             Consumer<Throwable> onError) {
                try {
                    long start = System.nanoTime();
                    ByteArrayOutputStream payload = new ByteArrayOutputStream(Math.max(32, contentLength));
                    marshaler.writeBinaryTo(payload);
                    HttpPost post = client.post();
                    post.header(h -> {
                        config.getHeadersSupplier().get().forEach((name, values) ->
                                values.forEach(value -> h.add(name, value)));
                        h.setContentType(config.getContentType()).setContentLength(payload.size()).keepalive(true);
                    });
                    ByteArrayOutputStream body = new ByteArrayOutputStream();
                    post.onResponseBody((response, bytes, end) -> {
                        if (bytes.length > 1024 * 1024 - body.size()) {
                            throw new IOException("OTLP response exceeds benchmark limit");
                        }
                        body.write(bytes);
                    });
                    post.body().write(payload.toByteArray());
                    CompletableFuture<HttpResponse> future = post.submit();
                    long remaining = config.getTimeoutNanos() - (System.nanoTime() - start);
                    TimerTask timeout = HashedWheelTimer.DEFAULT_TIMER.schedule(
                            () -> future.completeExceptionally(new TimeoutException("OTLP export timed out")),
                            Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)), TimeUnit.MILLISECONDS);
                    future.whenComplete((response, error) -> {
                        timeout.cancel();
                        if (error != null) {
                            onError.accept(error);
                            return;
                        }
                        final int status = response.statusCode();
                        final String message = response.getReasonPhrase();
                        final byte[] responseBytes = body.toByteArray();
                        onResponse.accept(new Response() {
                            public int statusCode() { return status; }
                            public String statusMessage() { return message; }
                            public byte[] responseBody() { return responseBytes; }
                        });
                    });
                } catch (Exception error) {
                    if (error instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    onError.accept(error);
                }
            }

            @Override
            public CompletableResultCode shutdown() {
                client.close();
                return CompletableResultCode.ofSuccess();
            }
        };
    }
}
