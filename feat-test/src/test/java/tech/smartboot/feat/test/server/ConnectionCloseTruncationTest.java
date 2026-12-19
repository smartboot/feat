/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without specific permission from the smartboot organization.
 */

package tech.smartboot.feat.test.server;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import tech.smartboot.feat.core.server.HttpHandler;
import tech.smartboot.feat.core.server.HttpRequest;
import tech.smartboot.feat.core.server.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 回归测试：大响应（超过写队列容量）在 {@code Connection: close} 形态下不得被截断。
 * <p>
 * 缺陷链路：请求带 {@code Connection: close} 时，{@code HttpMessageProcessor.keepConnection()}
 * 判定为非长连接并调用 {@code HttpResponseImpl.close()}，后者直接执行
 * {@code aioSession.close()}（等价 {@code close(true)}「立即关闭」）。
 * aio 的 {@code WriteBufferImpl.close()} 会先 {@code flush()} 一次、随后把队列中
 * 尚未写出的 VirtualBuffer 全部 {@code clean()} 掉，于是响应尾部被静默丢弃：
 * 客户端按 Content-Length 读到 EOF，得到 {@code curl: (18) transfer closed with N bytes remaining}，
 * 而服务端没有任何异常日志。
 * </p>
 * <p>
 * 触发条件不是「响应大」本身，而是「关闭连接那一刻写队列里还有数据」。
 * 回环下内核缓冲吞吐很高，写队列常常在 close 之前就被排空，因此本测试让客户端
 * 主动放缓读取节奏（8KB / 1ms）制造背压，把写队列稳定压在后面，避免偶发通过。
 * 队列容量为 16 × 8KB（{@code HttpServer} 里 {@code setWriteBuffer(writeBufferSize, 16)}），
 * 因此响应体取 4MB，远超队列可容纳的上限。
 * </p>
 * <p>
 * {@link #testKeepAliveKeepsFullBody()} 是对照组：同一个 4MB 响应走长连接必须完整送达，
 * 用来证明测试装置本身没有丢字节，失败只可能来自 close 路径。
 * </p>
 *
 * @author 三刀 zhengjunweimail@163.com
 * @version v1.0.0
 */
public class ConnectionCloseTruncationTest {
    private static final int SERVER_PORT = 8087;
    /**
     * 单个写队列 chunk 的读取粒度，配合 {@link #READ_INTERVAL_MS} 模拟慢客户端
     */
    private static final int READ_CHUNK = 8 * 1024;
    private static final long READ_INTERVAL_MS = 1L;
    /**
     * 响应体大小：必须远大于写队列容量（16 × 8KB = 128KB）
     */
    private static final int BODY_SIZE = 4 * 1024 * 1024;
    /**
     * 每轮都重新建连，多跑几轮以覆盖「关闭时刻队列是否恰好为空」的时序抖动
     */
    private static final int ROUNDS = 3;

    private static final byte[] BODY = new byte[BODY_SIZE];

    static {
        for (int i = 0; i < BODY_SIZE; i++) {
            BODY[i] = (byte) ('a' + (i % 26));
        }
    }

    private HttpServer bootstrap;

    @Before
    public void init() {
        bootstrap = new HttpServer();
        bootstrap.httpHandler(new HttpHandler() {
            @Override
            public void handle(HttpRequest request) throws Throwable {
                request.getResponse().setHeader("Content-Length", String.valueOf(BODY.length));
                OutputStream out = request.getResponse().getOutputStream();
                out.write(BODY);
                out.close();
            }
        });
        bootstrap.listen("127.0.0.1", SERVER_PORT);
    }

    @After
    public void destroy() {
        bootstrap.shutdown();
    }

    /**
     * Connection: close 形态（nginx 默认 proxy_http_version 1.0 + Connection: close 即此形态）
     * 必须完整输出响应体后再关闭连接
     */
    @Test
    public void testConnectionCloseKeepsFullBody() throws IOException {
        for (int round = 1; round <= ROUNDS; round++) {
            Response result = fetch(true);
            if (result.body.length != BODY.length) {
                Assert.fail("第 " + round + " 轮 Connection: close 响应被截断：收到 " + result.body.length
                        + " 字节，Content-Length 为 " + BODY.length
                        + "，缺失 " + (BODY.length - result.body.length) + " 字节");
            }
            Assert.assertTrue("第 " + round + " 轮 Connection: close 后服务端未关闭连接", result.eof);
            Assert.assertTrue("第 " + round + " 轮响应体内容与预期不一致", result.contentMatches());
        }
    }

    /**
     * 对照组：同样的响应走 keep-alive 必须完整送达，排除测试装置自身丢字节的可能
     */
    @Test
    public void testKeepAliveKeepsFullBody() throws IOException {
        Response result = fetch(false);
        Assert.assertEquals("keep-alive 响应被截断", BODY.length, result.body.length);
        Assert.assertTrue("keep-alive 响应体内容与预期不一致", result.contentMatches());
    }

    /**
     * 发起一次请求并读完响应体；{@code connectionClose} 为 true 时额外校验连接已被对端关闭
     */
    private static Response fetch(boolean connectionClose) throws IOException {
        Socket socket = new Socket("127.0.0.1", SERVER_PORT);
        try {
            socket.setSoTimeout(20000);
            OutputStream out = socket.getOutputStream();
            String request = "GET /big HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                    + (connectionClose ? "Connection: close\r\n" : "Connection: keep-alive\r\n") + "\r\n";
            out.write(request.getBytes(StandardCharsets.UTF_8));
            out.flush();

            InputStream in = socket.getInputStream();
            String headers = readHeaders(in);
            long contentLength = parseContentLength(headers);
            Assert.assertTrue("响应缺少 Content-Length: " + headers, contentLength > 0);

            ByteArrayOutputStream body = new ByteArrayOutputStream((int) contentLength);
            byte[] buf = new byte[READ_CHUNK];
            int remaining = (int) contentLength;
            boolean eof = false;
            while (remaining > 0) {
                int n = in.read(buf, 0, Math.min(buf.length, remaining));
                if (n < 0) {
                    eof = true;
                    break;
                }
                body.write(buf, 0, n);
                remaining -= n;
                if (READ_INTERVAL_MS > 0) {
                    sleepQuietly(READ_INTERVAL_MS);
                }
            }
            // 只有 close 形态才继续读到 EOF，keep-alive 下连接不会关闭
            if (connectionClose && !eof) {
                eof = in.read() < 0;
            }
            return new Response(body.toByteArray(), eof);
        } finally {
            socket.close();
        }
    }

    private static String readHeaders(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        int b;
        while ((b = in.read()) != -1) {
            head.write(b);
            if ((state == 0 || state == 2) && b == '\r') {
                state++;
            } else if ((state == 1 || state == 3) && b == '\n') {
                state++;
                if (state == 4) {
                    break;
                }
            } else {
                state = 0;
            }
        }
        return new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static long parseContentLength(String headers) {
        long contentLength = -1;
        for (String line : headers.split("\r\n")) {
            int idx = line.indexOf(':');
            if (idx > 0 && "Content-Length".equalsIgnoreCase(line.substring(0, idx).trim())) {
                contentLength = Long.parseLong(line.substring(idx + 1).trim());
            }
        }
        return contentLength;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static final class Response {
        private final byte[] body;
        private final boolean eof;

        private Response(byte[] body, boolean eof) {
            this.body = body;
            this.eof = eof;
        }

        private boolean contentMatches() {
            if (body.length != BODY.length) {
                return false;
            }
            for (int i = 0; i < body.length; i++) {
                if (body[i] != BODY[i]) {
                    Assert.fail("响应体第 " + i + " 字节不一致：expected=" + BODY[i] + ", actual=" + body[i]);
                }
            }
            return true;
        }
    }
}
