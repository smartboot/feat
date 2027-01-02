package bench.h2c;

import tech.smartboot.feat.Feat;
import tech.smartboot.feat.core.client.*;
import tech.smartboot.feat.core.common.HttpProtocol;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class H2cClient {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static HttpResponse await(CompletableFuture<HttpResponse> f) throws Exception {
        return f.get(10, TimeUnit.SECONDS);
    }

    private static void failed(CompletableFuture<HttpResponse> f) throws Exception {
        try { await(f); } catch (ExecutionException expected) { return; }
        throw new AssertionError("expected stream failure");
    }

    public static void main(String[] args) throws Exception {
        HttpClient client = Feat.httpClient("http://127.0.0.1:" + args[0],
                o -> o.protocol(HttpProtocol.HTTP_2).connectTimeout(3000).addHeader("x-default", "feat"));
        try {
            StringBuffer order = new StringBuffer();
            HttpGet slow = client.get("/slow");
            CompletableFuture<HttpResponse> a = slow.submit();
            CompletableFuture<Void> x = a.thenAccept(r -> order.append(r.body()).append(","));
            CompletableFuture<HttpResponse> b = client.get("/fast").submit();
            CompletableFuture<Void> y = b.thenAccept(r -> order.append(r.body()).append(","));
            CompletableFuture.allOf(x, y).get(10, TimeUnit.SECONDS);
            check("fast,slow,".equals(order.toString()), "streams serialized or body mismatch: " + order);
            check(HttpProtocol.HTTP_2.getProtocol().equals(await(a).getProtocol()), "protocol");

            byte[] bytes = new byte[256 * 1024 + 17];
            for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i * 31 + 7);
            HttpPost post = client.post("/echo");
            post.header(h -> h.setContentLength(bytes.length).add("x-repeat", "one").add("x-repeat", "two"));
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            AtomicBoolean header = new AtomicBoolean(), end = new AtomicBoolean(), copied = new AtomicBoolean();
            post.onResponseHeader(r -> {
                check(r.statusCode() == 200 && r.getContentLength() == bytes.length, "header");
                header.set(true);
            });
            post.onResponseBody((r, chunk, last) -> {
                check(header.get(), "body before response header");
                response.write(chunk);
                if (last) end.set(true);
            });
            post.body().write(bytes, 0, 17);
            ByteBuffer remaining = ByteBuffer.wrap(bytes, 17, bytes.length - 17);
            post.body().write(remaining, () -> copied.set(true));
            check(copied.get() && !remaining.hasRemaining(), "buffer copy");
            post.body().flush();
            HttpResponse echo = await(post.submit());
            check(Arrays.equals(bytes, response.toByteArray()) && end.get(), "streaming echo");
            check("ok".equals(echo.getTrailer("x-result")), "trailer");

            char[] chars = new char[25000];
            Arrays.fill(chars, '~');
            String large = new String(chars);
            HttpResponse headers = await(client.get("/headers").header(h -> h.add("x-probe", large)).submit());
            check(large.equals(headers.getHeader("x-large")), "large header");
            check(headers.getHeaders("x-repeat").containsAll(Arrays.asList("one", "two")), "duplicate response header");
            check(await(client.get("/empty").submit()).statusCode() == 204, "empty body");
            failed(client.get("/reset").submit());
            HttpGet cancel = client.get("/cancel");
            CompletableFuture<HttpResponse> cancelled = cancel.submit();
            Thread.sleep(150);
            cancel.close();
            check(cancelled.isCancelled(), "cancel failed");
            check("after".equals(await(client.get("/after").submit()).body()), "stream failure affected connection");
            System.out.println("H2C_RESULT echoBytes=" + response.size() + " order=" + order
                    + " protocol=" + echo.getProtocol() + " headerBodyTrailerCallbacks=true cancellation=true");
        } finally {
            client.close();
        }
    }
}
