/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */
package tech.smartboot.feat.test.client;

import tech.smartboot.feat.core.client.HttpClient;
import tech.smartboot.feat.core.client.HttpGet;
import tech.smartboot.feat.core.client.HttpResponse;
import com.sun.net.httpserver.HttpServer;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HttpClientUrlTest {
    @Test
    public void queryWithoutPathUsesRootRequestTarget() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            server.setSoTimeout(5000);
            CompletableFuture<String> requestLine = CompletableFuture.supplyAsync(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(5000);
                    BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    String line = reader.readLine();
                    for (String header = reader.readLine(); header != null && !header.isEmpty(); header = reader.readLine()) {
                        // Consume the remaining headers.
                    }
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().flush();
                    return line;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            HttpClient client = new HttpClient("http://127.0.0.1:" + server.getLocalPort() + "?next=/a:b");
            try {
                client.get().submit().get(5, TimeUnit.SECONDS);
                assertEquals("GET /?next=/a:b HTTP/1.1", requestLine.get(5, TimeUnit.SECONDS));
            } finally {
                client.close();
            }
        }
    }

    @Test
    public void requestTimeoutWithContinuousResponse() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/slow", exchange -> {
            try {
                exchange.sendResponseHeaders(200, 30);
                for (int i = 0; i < 30; i++) {
                    exchange.getResponseBody().write('x');
                    exchange.getResponseBody().flush();
                    Thread.sleep(100);
                }
            } catch (IOException expectedWhenClientTimesOut) {
                // The timed-out connection is closed by the client.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.createContext("/fast", exchange -> {
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("ok".getBytes(StandardCharsets.US_ASCII));
            exchange.close();
        });
        server.start();
        HttpClient client = new HttpClient("http://127.0.0.1:" + server.getAddress().getPort());
        try {
            client.options().connectTimeout(1000).requestTimeout(1000).idleTimeout(5000).maxConnections(1);
            assertEquals("ok", client.get("/fast").header(h -> h.keepalive(true))
                    .submit().get(5, TimeUnit.SECONDS).body());
            AtomicInteger chunks = new AtomicInteger();
            CompletableFuture<Throwable> failure = new CompletableFuture<>();
            HttpGet request = client.get("/slow").header(h -> h.keepalive(true));
            request.onResponseBody((response, bytes, end) -> {
                if (!end) {
                    chunks.incrementAndGet();
                }
            });
            CompletableFuture<HttpResponse> result = request.onFailure(failure::complete).submit();
            try {
                result.get(5, TimeUnit.SECONDS);
                fail("continuous response must not reset requestTimeout");
            } catch (ExecutionException e) {
                assertTrue(e.getCause().toString(), e.getCause() instanceof TimeoutException);
            }
            assertTrue(failure.get(5, TimeUnit.SECONDS) instanceof TimeoutException);
            assertTrue("response was still arriving before timeout", chunks.get() >= 2);
            assertEquals("ok", client.get("/fast").submit().get(5, TimeUnit.SECONDS).body());

            // Disabled timeout preserves long-running response behavior.
            client.options().requestTimeout(0);
            assertEquals(30, client.get("/slow").submit().get(5, TimeUnit.SECONDS).body().length());
        } finally {
            client.close();
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @Test
    public void queryWithoutPortDoesNotBecomePartOfHost() {
        HttpClient client = new HttpClient("http://example.com?x=1");
        try {
            assertEquals("example.com", client.options().getHost());
            assertEquals(80, client.options().getPort());
        } finally {
            client.close();
        }
    }
}
