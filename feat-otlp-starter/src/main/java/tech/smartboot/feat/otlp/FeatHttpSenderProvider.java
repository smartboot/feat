package tech.smartboot.feat.otlp;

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
 * The SDK batch/metric worker waits for the response; the configured timeout
 * bounds that wait but not necessarily connection acquisition or body writes.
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
                CompletableFuture<HttpResponse> future = null;
                Response result;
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
                    future = post.submit();
                    // Called by the SDK batch/metric worker in this fixture. No extra executor.
                    HttpResponse response = future.get(Math.max(1, config.getTimeoutNanos()
                            - (System.nanoTime() - start)), TimeUnit.NANOSECONDS);
                    final int status = response.statusCode();
                    final String message = response.getReasonPhrase();
                    final byte[] responseBytes = body.toByteArray();
                    result = new Response() {
                        public int statusCode() { return status; }
                        public String statusMessage() { return message; }
                        public byte[] responseBody() { return responseBytes; }
                    };
                } catch (Exception error) {
                    // Completing exceptionally invokes Feat's existing connection release callback.
                    // It cannot close a connection that already completed successfully and was reused.
                    if (future != null && (error instanceof TimeoutException || error instanceof InterruptedException)) {
                        future.completeExceptionally(error);
                    }
                    if (error instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    onError.accept(error);
                    return;
                }
                onResponse.accept(result);
            }

            @Override
            public CompletableResultCode shutdown() {
                client.close();
                return CompletableResultCode.ofSuccess();
            }
        };
    }
}
