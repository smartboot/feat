package tech.smartboot.feat.otlp;

import io.opentelemetry.exporter.internal.http.HttpSender;
import io.opentelemetry.exporter.internal.http.HttpSenderConfig;
import io.opentelemetry.exporter.internal.http.HttpSenderProvider;
import io.opentelemetry.exporter.internal.marshal.Marshaler;
import io.opentelemetry.sdk.common.CompletableResultCode;
import tech.smartboot.feat.Feat;
import tech.smartboot.feat.core.client.HttpClient;
import tech.smartboot.feat.core.client.HttpPost;
import tech.smartboot.feat.core.client.stream.BytesStream;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Experimental HTTP transport for the OpenTelemetry 1.49 internal Sender SPI.
 *
 * <p>Not registered automatically: the starter continues to use the official
 * sender. To experiment in an application, exclude the official sender and
 * register this class in
 * {@code META-INF/services/io.opentelemetry.exporter.internal.http.HttpSenderProvider}.
 * This supports plain HTTP/Protobuf and SDK compression, without retry or proxy;
 * it does not provide gRPC or TLS. The internal SPI may change across SDK versions.
 * Response completion is asynchronous and uses Feat HttpClient's request timeout.
 * Connection acquisition and body writes may still block.
 */
public final class FeatHttpSenderProvider implements HttpSenderProvider {
    @Override
    public HttpSender createSender(HttpSenderConfig config) {
        if (!config.getEndpoint().startsWith("http://") || config.getExportAsJson()
                || config.getRetryPolicy() != null || config.getProxyOptions() != null
                || config.getExecutorService() != null) {
            throw new IllegalArgumentException("Feat Sender requires HTTP/Protobuf without retry, proxy or a custom executor");
        }
        HttpClient client = Feat.httpClient(config.getEndpoint(), options -> options
                .connectTimeout((int) Math.min(Integer.MAX_VALUE, Math.max(1, TimeUnit.NANOSECONDS.toMillis(
                        Math.min(config.getConnectTimeoutNanos(), config.getTimeoutNanos())))))
                .requestTimeout(config.getTimeoutNanos() == Long.MAX_VALUE ? 0 :
                        (int) Math.min(Integer.MAX_VALUE, Math.max(1, TimeUnit.NANOSECONDS.toMillis(config.getTimeoutNanos()))))
                .idleTimeout(30000).maxConnections(2));
        return new HttpSender() {
            @Override
            public void send(Marshaler marshaler, int contentLength, Consumer<Response> onResponse,
                             Consumer<Throwable> onError) {
                HttpPost post = null;
                try {
                    ByteArrayOutputStream payload = new ByteArrayOutputStream(Math.max(32, contentLength));
                    if (config.getCompressor() == null) {
                        marshaler.writeBinaryTo(payload);
                    } else {
                        try (OutputStream compressed = config.getCompressor().compress(payload)) {
                            marshaler.writeBinaryTo(compressed);
                        }
                    }
                    Map<String, List<String>> headers = config.getHeadersSupplier().get();
                    post = client.post();
                    post.header(h -> {
                        if (headers != null) {
                            headers.forEach((name, values) -> values.forEach(value -> h.add(name, value)));
                        }
                        if (config.getCompressor() != null) {
                            h.set("Content-Encoding", config.getCompressor().getEncoding());
                        }
                        h.setContentType(config.getContentType()).setContentLength(payload.size()).keepalive(true);
                    });
                    BytesStream body = new BytesStream(1024 * 1024);
                    post.onResponseBody(body);
                    post.body().write(payload.toByteArray());
                    post.onFailure(onError).onSuccess(response -> {
                        final int status = response.statusCode();
                        final String message = response.getReasonPhrase();
                        final byte[] responseBytes = body.body();
                        onResponse.accept(new Response() {
                            public int statusCode() { return status; }
                            public String statusMessage() { return message; }
                            public byte[] responseBody() { return responseBytes; }
                        });
                    }).submit();
                } catch (Exception error) {
                    if (post != null) {
                        try {
                            post.close();
                        } catch (RuntimeException closeError) {
                            error.addSuppressed(closeError);
                        }
                    }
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
