package tech.smartboot.feat.core.client;

import tech.smartboot.feat.core.common.HttpProtocol;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Bounded request buffering for the experimental h2c transport. */
final class Http2RestImpl extends HttpRestImpl {
    private final HttpClient client;
    private final ByteArrayOutputStream payload = new ByteArrayOutputStream();
    private boolean submitted;
    private final RequestBody body = new RequestBody() {
        @Override
        public RequestBody write(byte[] bytes, int offset, int len) {
            try {
                checkWritable(len);
                payload.write(bytes, offset, len);
            } catch (Exception e) {
                getCompletableFuture().completeExceptionally(e);
            }
            return this;
        }

        @Override
        public void write(ByteBuffer buffer, Runnable callback) {
            try {
                checkWritable(buffer.remaining());
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                payload.write(bytes, 0, bytes.length);
                if (callback != null) callback.run();
            } catch (Exception e) {
                getCompletableFuture().completeExceptionally(e);
            }
        }

        @Override
        public RequestBody flush() {
            willSendRequest();
            return this;
        }
    };

    Http2RestImpl(HttpClient client) {
        super(null);
        this.client = client;
        getResponse().setProtocol(HttpProtocol.HTTP_2.getProtocol());
        getResponse().setReasonPhrase("");
    }

    private void checkWritable(int len) {
        if (submitted || getCompletableFuture().isDone() || len < 0 || len > 2 * 1024 * 1024 - payload.size())
            throw new IllegalStateException("experimental HTTP/2 request body limit or already submitted");
        willSendRequest();
    }

    @Override
    public RequestBody body() {
        return body;
    }

    @Override
    void writeFormBody(byte[] bytes) {
        body.write(bytes).flush();
    }

    @Override
    public CompletableFuture<HttpResponse> submit() {
        if (!submitted) {
            submitted = true;
            try {
                willSendRequest();
                if (!getCompletableFuture().isDone()) client.submitHttp2(this, payload.toByteArray());
            } catch (Exception e) {
                getCompletableFuture().completeExceptionally(e);
            }
            payload.reset();
        }
        CompletableFuture future = getCompletableFuture();
        return future;
    }

    @Override
    public HttpRest onSSE(Predicate<HttpResponse> predicate, Consumer<SseClient> consumer) {
        throw new UnsupportedOperationException("SSE is not supported by the finite h2c prototype");
    }

    @Override
    public void close() {
        getCompletableFuture().cancel(false);
    }
}
