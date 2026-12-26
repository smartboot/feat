import tech.smartboot.feat.Feat;
import tech.smartboot.feat.core.server.HttpServer;
import tech.smartboot.feat.core.server.WebSocketRequest;
import tech.smartboot.feat.core.server.WebSocketResponse;
import tech.smartboot.feat.core.server.upgrade.websocket.WebSocketUpgrade;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

// Run with JDK 17+ against compiled feat-core and its runtime dependencies.
public class HttpUpgradeRegression {
    private static final int PORT = 18084;
    private static final String H2C = "Connection: Upgrade, HTTP2-Settings\r\n"
            + "Upgrade: h2c\r\nHTTP2-Settings: AAEAAEAAAAIAAAAAAAMAAAAAAAQBAAAAAAUAAEAA\r\n";

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int value; (value = input.read()) != -1;) {
            if (value == '\n') return bytes.toString(StandardCharsets.US_ASCII).trim();
            bytes.write(value);
        }
        throw new EOFException("Connection closed before response was complete");
    }

    private static void exchange(Socket socket, InputStream input, String method, String extra, String body, String expected)
            throws IOException {
        String wire = method + " / HTTP/1.1\r\nHost: localhost\r\n" + extra + "\r\n" + body;
        socket.getOutputStream().write(wire.getBytes(StandardCharsets.US_ASCII));
        String status = line(input);
        if (!status.equals("HTTP/1.1 200 OK")) throw new AssertionError(status);
        int length = -1;
        for (String header; !(header = line(input)).isEmpty();) {
            if (header.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                length = Integer.parseInt(header.substring(header.indexOf(':') + 1).trim());
            }
        }
        if (length < 0 || !expected.equals(new String(input.readNBytes(length), StandardCharsets.UTF_8))) {
            throw new AssertionError("Unexpected response body for " + method);
        }
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = Feat.httpServer().httpHandler(request -> {
            if ("/ws".equals(request.getRequestURI())) {
                if (!request.getInputStream().isFinished()) {
                    throw new AssertionError("Unaccepted upgrade is not an HTTP body");
                }
                request.upgrade(new WebSocketUpgrade() {
                    @Override
                    public void handleTextMessage(WebSocketRequest req, WebSocketResponse res, String text) {
                        res.sendTextMessage(text);
                    }
                });
                if (request.getInputStream().isFinished()) {
                    throw new AssertionError("Accepted upgrade stream must be readable");
                }
                return;
            }
            byte[] response = "POST".equals(request.getMethod().toString())
                    ? request.getInputStream().readAllBytes() : new byte[0];
            if (response.length == 0) response = "ok".getBytes(StandardCharsets.UTF_8);
            request.getResponse().setContentLength(response.length);
            request.getResponse().write(response);
        });
        try {
            server.listen(PORT);
            try (Socket socket = new Socket("127.0.0.1", PORT)) {
                socket.setSoTimeout(3000);
                InputStream input = new BufferedInputStream(socket.getInputStream());
                // The handler declines h2c, so an unframed request has no HTTP body.
                exchange(socket, input, "GET", H2C, "", "ok");
                exchange(socket, input, "DELETE", "", "", "ok");
                exchange(socket, input, "POST", H2C + "Content-Length: 3\r\n", "abc", "abc");
                exchange(socket, input, "POST", H2C + "Transfer-Encoding: chunked\r\n",
                        "3\r\nxyz\r\n0\r\n\r\n", "xyz");
                exchange(socket, input, "GET", "", "", "ok");
            }
            CompletableFuture<String> echo = new CompletableFuture<>();
            WebSocket ws = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://127.0.0.1:" + PORT + "/ws"), new WebSocket.Listener() {
                        @Override
                        public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            echo.complete(data.toString());
                            return WebSocket.Listener.super.onText(webSocket, data, last);
                        }
                    }).get(5, TimeUnit.SECONDS);
            try {
                ws.sendText("echo", true).get(5, TimeUnit.SECONDS);
                if (!"echo".equals(echo.get(5, TimeUnit.SECONDS))) throw new AssertionError("WebSocket echo");
            } finally {
                ws.abort();
            }
            System.out.println("PASS unsupported h2c fallback, HTTP body framing and WebSocket upgrade");
        } finally {
            server.shutdown();
        }
    }
}
