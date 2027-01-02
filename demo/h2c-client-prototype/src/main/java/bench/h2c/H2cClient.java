package bench.h2c;

import io.github.smartboot.socket.AbstractMessageProcessor;
import io.github.smartboot.socket.Protocol;
import io.github.smartboot.socket.StateMachineEnum;
import io.github.smartboot.socket.transport.AioQuickClient;
import io.github.smartboot.socket.transport.AioSession;
import io.github.smartboot.socket.transport.WriteBuffer;
import tech.smartboot.feat.core.common.codec.h2.codec.*;
import tech.smartboot.feat.core.common.codec.h2.hpack.Decoder;
import tech.smartboot.feat.core.common.codec.h2.hpack.Encoder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Isolated h2c prior-knowledge experiment. One physical connection, bounded finite requests. */
public final class H2cClient implements AutoCloseable {
    private static final int FRAME = 16384, WINDOW = 65535, LIMIT = 2 * 1024 * 1024;
    private static final int DATA = 0, HEADERS = 1, RST = 3, SETTINGS = 4,
            PUSH = 5, PING = 6, GOAWAY = 7, UPDATE = 8, CONT = 9;
    private static final int END = 1, END_HEADERS = 4, PADDED = 8, PRIORITY = 32;
    private final AioQuickClient client;
    private final String authority;
    private final Encoder encoder = new Encoder(4096);
    private final Decoder decoder = new Decoder(4096);
    private final Map<Integer, Stream> streams = new LinkedHashMap<>();
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private AioSession session;
    private int nextId = 1, peerFrame = FRAME, peerInitial = WINDOW, peerConcurrent = Integer.MAX_VALUE, peerHeaders = 65536;
    private long sendWindow = WINDOW;
    private int receiveWindow = WINDOW, continuationId, headerBytes;
    private boolean firstSettings, draining, closed, continuationEnd;
    private int sentUpdates, receivedUpdates, blocked, peakStreams, continuationFrames, pingAcks;

    public H2cClient(String host, int port) throws Exception {
        authority = host + ":" + port;
        Processor processor = new Processor();
        client = new AioQuickClient(host, port, processor, processor);
        client.setReadBufferSize(4096);
        client.connectTimeout(3000);
        try {
            client.start();
            ready.get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            client.shutdown();
            throw e;
        }
    }

    public static final class Response {
        public final int status;
        public final byte[] body;
        public final Map<String, String> headers, trailers;
        Response(Stream stream) {
            status = stream.status;
            body = stream.received.toByteArray();
            headers = new LinkedHashMap<>(stream.headers);
            trailers = new LinkedHashMap<>(stream.trailers);
        }
    }

    private static final class Stream {
        final int id;
        final byte[] body;
        final CompletableFuture<Response> result = new CompletableFuture<>();
        final ByteArrayOutputStream received = new ByteArrayOutputStream();
        final Map<String, String> headers = new LinkedHashMap<>(), trailers = new LinkedHashMap<>();
        int offset, status, receiveWindow = WINDOW;
        long sendWindow;
        boolean sentEnd;
        Stream(int id, byte[] body, long window) {
            this.id = id; this.body = body; sendWindow = window;
        }
    }

    public synchronized CompletableFuture<Response> request(String method, String path,
                                                             Map<String, String> headers, byte[] body) throws IOException {
        if (closed || draining || !ready.isDone() || ready.isCompletedExceptionally()) {
            throw new IOException("connection unavailable");
        }
        // No unbounded queue or speculative connections in the prototype.
        if (streams.size() >= Math.min(16, peerConcurrent) || body.length > LIMIT || nextId <= 0) {
            throw new IOException("prototype stream/body limit reached");
        }
        if (!("GET".equals(method) || "POST".equals(method)) || !path.startsWith("/")) {
            throw new IOException("only finite GET/POST origin-form requests");
        }
        Map<String, String> request = new LinkedHashMap<>();
        request.put(":method", method);
        request.put(":scheme", "http");
        request.put(":authority", authority);
        request.put(":path", path);
        request.put("content-length", Integer.toString(body.length));
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey().toLowerCase(Locale.ROOT);
            if (name.startsWith(":") || Arrays.asList("connection", "transfer-encoding", "upgrade",
                    "keep-alive", "proxy-connection", "host", "content-length").contains(name)
                    || ("te".equals(name) && !"trailers".equalsIgnoreCase(header.getValue()))) {
                throw new IOException("unsupported HTTP/2 header " + name);
            }
            request.put(name, header.getValue());
        }
        int size = 0;
        for (Map.Entry<String, String> h : request.entrySet()) {
            size += h.getKey().length() + h.getValue().length() + 32;
        }
        if (size > peerHeaders) throw new IOException("request header limit");
        int id = nextId;
        nextId += 2;
        Stream stream = new Stream(id, body.clone(), peerInitial);
        streams.put(id, stream);
        peakStreams = Math.max(peakStreams, streams.size());
        try {
            writeHeaders(id, request, body.length == 0);
            stream.sentEnd = body.length == 0;
            pump();
            session.writeBuffer().flush();
        } catch (Exception e) {
            fail(e);
            session.close();
            throw new IOException(e);
        }
        stream.result.whenComplete((response, cause) -> {
            if (stream.result.isCancelled()) cancel(stream.id);
        });
        return stream.result;
    }

    private void writeHeaders(int id, Map<String, String> headers, boolean end) throws IOException {
        ByteArrayOutputStream block = new ByteArrayOutputStream();
        ByteBuffer buffer = ByteBuffer.allocate(1024);
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey();
            encoder.header(name, header.getValue(),
                    "authorization".equals(name) || "cookie".equals(name) || "proxy-authorization".equals(name));
            boolean finished;
            do {
                finished = encoder.encode(buffer);
                block.write(buffer.array(), 0, buffer.position());
                buffer.clear();
            } while (!finished);
        }
        byte[] bytes = block.toByteArray();
        int frameSize = Math.min(peerFrame, FRAME);
        for (int offset = 0; offset < bytes.length;) {
            int n = Math.min(frameSize, bytes.length - offset);
            ByteBuffer fragment = ByteBuffer.wrap(Arrays.copyOfRange(bytes, offset, offset + n));
            int flags = (offset + n == bytes.length ? END_HEADERS : 0);
            if (offset == 0) {
                HeadersFrame frame = new HeadersFrame(id, flags | (end ? END : 0), 0);
                frame.setFragment(fragment);
                frame.writeTo(session.writeBuffer());
            } else {
                ContinuationFrame frame = new ContinuationFrame(id, flags, 0);
                frame.setFragment(fragment);
                frame.writeTo(session.writeBuffer());
            }
            offset += n;
        }
    }

    private void pump() throws IOException {
        boolean progress;
        do {
            progress = false;
            for (Stream s : streams.values()) {
                if (s.sentEnd) continue;
                int n = (int) Math.min(Math.min(Math.min(sendWindow, s.sendWindow), Math.min(peerFrame, FRAME)),
                        s.body.length - s.offset);
                if (n <= 0) { blocked++; continue; }
                boolean end = s.offset + n == s.body.length;
                new DataFrame(s.id, end ? END : 0, n).writeTo(session.writeBuffer(), s.body, s.offset, n);
                s.offset += n;
                sendWindow -= n;
                s.sendWindow -= n;
                s.sentEnd = end;
                progress = true;
            }
        } while (progress);
    }

    private void writeControl(int type, int flags, int id, byte[] payload) throws IOException {
        WriteBuffer out = session.writeBuffer();
        out.writeInt((payload.length << 8) | type);
        out.writeByte((byte) flags);
        out.writeInt(id);
        out.write(payload);
    }

    private void update(int id, int amount) throws IOException {
        writeControl(UPDATE, 0, id, ByteBuffer.allocate(4).putInt(amount).array());
        sentUpdates++;
    }

    private void cancel(int id) {
        synchronized (this) {
            if (streams.remove(id) == null || closed) return;
            try {
                writeControl(RST, 0, id, ByteBuffer.allocate(4).putInt(8).array());
                session.writeBuffer().flush();
            } catch (IOException e) {
                fail(e);
                session.close();
            }
        }
    }

    private void finish(Stream s) throws IOException {
        if (s.status < 200) throw new IOException("missing final response status");
        if (!s.sentEnd) {
            // A peer may answer before consuming all request data.
            writeControl(RST, 0, s.id, ByteBuffer.allocate(4).putInt(8).array());
        }
        streams.remove(s.id);
        s.result.complete(new Response(s));
    }

    private void accept(Frame f) throws IOException {
        if (!firstSettings && (f.type != SETTINGS || (f.flags & END) != 0)) {
            throw new IOException("peer preface is not SETTINGS");
        }
        if (continuationId != 0 && (f.type != CONT || f.id != continuationId)) {
            throw new IOException("interleaved header block");
        }
        ByteBuffer p = ByteBuffer.wrap(f.payload);
        switch (f.type) {
            case SETTINGS:
                if (f.id != 0 || ((f.flags & END) != 0 && p.hasRemaining()) || p.remaining() % 6 != 0)
                    throw new IOException("invalid SETTINGS");
                if ((f.flags & END) != 0) break;
                while (p.hasRemaining()) {
                    int key = p.getShort() & 0xffff;
                    long value = p.getInt() & 0xffffffffL;
                    switch (key) {
                        case 1: encoder.setMaxCapacity((int) Math.min(4096, value)); break;
                        case 2: if (value != 0) throw new IOException("invalid server push setting"); break;
                        case 3: peerConcurrent = (int) Math.min(Integer.MAX_VALUE, value); break;
                        case 4:
                            if (value > Integer.MAX_VALUE) throw new IOException("invalid initial window");
                            for (Stream s : streams.values()) {
                                s.sendWindow += value - peerInitial;
                                if (s.sendWindow > Integer.MAX_VALUE) throw new IOException("stream window overflow");
                            }
                            peerInitial = (int) value;
                            break;
                        case 5:
                            if (value < FRAME || value > 0xffffff) throw new IOException("invalid max frame size");
                            peerFrame = (int) value;
                            break;
                        case 6: peerHeaders = (int) Math.min(65536, value); break;
                        default: // unknown settings are ignored; local header bound remains in force.
                    }
                }
                new SettingsFrame(0, true).writeTo(session.writeBuffer());
                firstSettings = true;
                ready.complete(null);
                pump();
                break;
            case UPDATE:
                if (p.remaining() != 4) throw new IOException("invalid WINDOW_UPDATE");
                WindowUpdateFrame window = new WindowUpdateFrame(f.id, f.flags, 4);
                window.decode(p);
                long inc = window.getUpdate() & 0x7fffffffL;
                if (inc == 0) throw new IOException("zero window increment");
                if (f.id == 0) {
                    if ((sendWindow += inc) > Integer.MAX_VALUE) throw new IOException("connection window overflow");
                } else if (streams.containsKey(f.id)) {
                    if ((streams.get(f.id).sendWindow += inc) > Integer.MAX_VALUE) throw new IOException("stream window overflow");
                }
                receivedUpdates++;
                pump();
                break;
            case HEADERS:
            case CONT:
                if (f.id == 0 || (f.type == CONT && continuationId != f.id)) throw new IOException("invalid header stream");
                Stream s = streams.get(f.id);
                // Even closed stream header blocks must be decoded to preserve the connection HPACK state.
                if (f.type == HEADERS) {
                    continuationId = f.id;
                    continuationEnd = (f.flags & END) != 0;
                    headerBytes = 0;
                    // Normalize padding/priority locally: the shared HEADERS decoder is incomplete for padded input.
                    int pad = (f.flags & PADDED) == 0 ? 0 : p.get() & 0xff;
                    if ((f.flags & PRIORITY) != 0) p.position(p.position() + 5);
                    if (pad > p.remaining()) throw new IOException("invalid header padding");
                    p.limit(p.limit() - pad);
                    HeadersFrame frame = new HeadersFrame(f.id, f.flags & ~(PADDED | PRIORITY), p.remaining());
                    if (!frame.decode(p)) throw new IOException("incomplete HEADERS");
                    p = frame.getFragment();
                } else {
                    continuationFrames++;
                }
                boolean last = (f.flags & END_HEADERS) != 0;
                final Map<String, String> target = s == null ? null : s.status >= 200 ? s.trailers : s.headers;
                decoder.decode(p, last, (name, value) -> {
                    headerBytes += name.length() + value.length() + 32;
                    if (headerBytes > 65536) throw new IllegalStateException("response header limit");
                    if (target != null) target.put(name.toString(), value.toString());
                });
                if (last) {
                    continuationId = 0;
                    if (s != null) {
                        if (s.status < 200) {
                            String status = s.headers.remove(":status");
                            if (status == null) throw new IOException("missing :status");
                            s.status = Integer.parseInt(status);
                            if (s.status < 200) s.headers.clear();
                        }
                        if (continuationEnd) finish(s);
                    }
                }
                break;
            case DATA:
                if (f.id == 0) throw new IOException("DATA on connection");
                int length = p.remaining();
                receiveWindow -= length;
                if (receiveWindow < 0) throw new IOException("connection receive window exhausted");
                Stream stream = streams.get(f.id);
                if (stream != null) {
                    if (stream.status < 200) throw new IOException("DATA before final headers");
                    stream.receiveWindow -= length;
                    if (stream.receiveWindow < 0) throw new IOException("stream receive window exhausted");
                    int pad = (f.flags & PADDED) == 0 ? 0 : p.get() & 0xff;
                    if (pad > p.remaining()) throw new IOException("invalid DATA padding");
                    p.limit(p.limit() - pad);
                    if (stream.received.size() + p.remaining() > LIMIT) throw new IOException("response body limit");
                    if (p.hasRemaining()) {
                        DataFrame data = new DataFrame(f.id, f.flags & ~PADDED, p.remaining());
                        if (!data.decode(p)) throw new IOException("incomplete DATA");
                        byte[] content = data.getData();
                        stream.received.write(content, 0, content.length);
                    }
                    if (length > 0) {
                        update(f.id, length);
                        stream.receiveWindow += length;
                    }
                    if ((f.flags & END) != 0) finish(stream);
                }
                if (length > 0) {
                    update(0, length);
                    receiveWindow += length;
                }
                break;
            case PING:
                if (f.id != 0 || p.remaining() != 8) throw new IOException("invalid PING");
                if ((f.flags & END) == 0) {
                    writeControl(PING, END, 0, f.payload);
                    pingAcks++;
                }
                break;
            case RST:
                if (f.id == 0 || p.remaining() != 4) throw new IOException("invalid RST_STREAM");
                ResetStreamFrame reset = new ResetStreamFrame(f.id, f.flags, 4);
                reset.decode(p);
                Stream aborted = streams.remove(f.id);
                if (aborted != null) aborted.result.completeExceptionally(new IOException("RST_STREAM " + reset.getErrorCode()));
                break;
            case GOAWAY:
                if (f.id != 0 || p.remaining() < 8) throw new IOException("invalid GOAWAY");
                GoAwayFrame go = new GoAwayFrame(0, f.flags, p.remaining());
                go.decode(p);
                draining = true;
                for (Stream active : new ArrayList<>(streams.values())) {
                    if (active.id > (go.getLastStream() & 0x7fffffff)) {
                        streams.remove(active.id);
                        active.result.completeExceptionally(new IOException("GOAWAY: stream not processed"));
                    }
                }
                break;
            case PUSH: throw new IOException("server push disabled");
            default: // Ignore unsupported extension/priority frames.
        }
        session.writeBuffer().flush();
    }

    private synchronized void fail(Throwable cause) {
        if (closed) return;
        closed = true;
        ready.completeExceptionally(cause);
        List<Stream> active = new ArrayList<>(streams.values());
        streams.clear();
        for (Stream s : active) s.result.completeExceptionally(cause);
    }

    public synchronized String stats() {
        return "peakStreams=" + peakStreams + " blocked=" + blocked + " receivedUpdates=" + receivedUpdates
                + " sentUpdates=" + sentUpdates + " continuationFrames=" + continuationFrames + " pingAcks=" + pingAcks
                + " active=" + streams.size();
    }

    @Override public void close() {
        fail(new IOException("client closed"));
        client.shutdown();
    }

    /** Independent server test entry point; all assertions run on the caller thread. */
    public static void main(String[] args) throws Exception {
        Map<String, String> none = Collections.emptyMap();
        byte[] empty = new byte[0];
        try (H2cClient h2 = new H2cClient("127.0.0.1", Integer.parseInt(args[0]))) {
            StringBuffer completionOrder = new StringBuffer();
            CompletableFuture<Response> slow = h2.request("GET", "/slow", none, empty);
            CompletableFuture<Void> slowDone = slow.thenAccept(r -> completionOrder.append("slow,"));
            CompletableFuture<Response> fast = h2.request("GET", "/fast", none, empty);
            CompletableFuture<Void> fastDone = fast.thenAccept(r -> completionOrder.append("fast,"));
            CompletableFuture.allOf(slowDone, fastDone).get(10, TimeUnit.SECONDS);
            require("fast,slow,".contentEquals(completionOrder), "completion order: " + completionOrder);
            require("slow".equals(new String(slow.get().body, StandardCharsets.US_ASCII)), "slow body");
            require("fast".equals(new String(fast.get().body, StandardCharsets.US_ASCII)), "fast body");
            require(h2.peakStreams >= 2, "not multiplexed");

            byte[] data = new byte[256 * 1024 + 17];
            for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31 + 7);
            int priorBlocked = h2.blocked;
            Response response = h2.request("POST", "/echo", none, data).get(20, TimeUnit.SECONDS);
            require(response.status == 200 && Arrays.equals(data, response.body), "echo corrupt");
            require("ok".equals(response.trailers.get("x-result")), "missing trailer");
            require(h2.blocked > priorBlocked && h2.receivedUpdates > 0 && h2.sentUpdates > 0, "flow control not exercised");

            char[] chars = new char[25000];
            Arrays.fill(chars, '~');
            Map<String, String> large = Collections.singletonMap("x-probe", new String(chars));
            response = h2.request("GET", "/headers", large, empty).get(10, TimeUnit.SECONDS);
            require(response.status == 200 && response.headers.get("x-large").length() == 25000, "large header");
            require(h2.continuationFrames > 0, "no inbound CONTINUATION");
            response = h2.request("GET", "/empty", none, empty).get(10, TimeUnit.SECONDS);
            require(response.status == 204 && response.body.length == 0, "empty response");

            try {
                h2.request("GET", "/reset", none, empty).get(10, TimeUnit.SECONDS);
                throw new AssertionError("reset did not fail request");
            } catch (java.util.concurrent.ExecutionException expected) {
                require(expected.getCause().getMessage().contains("RST_STREAM"), "not a stream-local reset");
            }
            CompletableFuture<Response> cancelled = h2.request("GET", "/cancel", none, empty);
            require(cancelled.cancel(false), "cancellation failed");
            response = h2.request("GET", "/after", none, empty).get(10, TimeUnit.SECONDS);
            require(response.status == 200 && "after".equals(new String(response.body, StandardCharsets.US_ASCII)),
                    "connection unusable after reset/cancel");
            require(h2.pingAcks > 0 && h2.streams.isEmpty(), "ping/lifecycle");
            System.out.println("H2C_RESULT " + h2.stats() + " echoBytes=" + data.length + " order=" + completionOrder);
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static final class Frame {
        final int type, flags, id;
        final byte[] payload;
        Frame(int type, int flags, int id, byte[] payload) {
            this.type = type; this.flags = flags; this.id = id; this.payload = payload;
        }
    }

    private final class Processor extends AbstractMessageProcessor<Frame> implements Protocol<Frame> {
        private final ByteBuffer header = ByteBuffer.allocate(9);
        private ByteBuffer payload;
        private int type, flags, id;

        private void copy(ByteBuffer src, ByteBuffer dst) {
            int n = Math.min(src.remaining(), dst.remaining());
            int limit = src.limit();
            src.limit(src.position() + n);
            dst.put(src);
            src.limit(limit);
        }

        @Override public Frame decode(ByteBuffer input, AioSession session) {
            if (payload == null) {
                copy(input, header);
                if (header.hasRemaining()) return null;
                header.flip();
                int length = (header.get() & 255) << 16 | (header.get() & 255) << 8 | (header.get() & 255);
                type = header.get() & 255;
                flags = header.get() & 255;
                id = header.getInt() & 0x7fffffff;
                header.clear();
                if (length > FRAME) throw new IllegalStateException("peer exceeded frame size");
                payload = ByteBuffer.allocate(length);
            }
            copy(input, payload);
            if (payload.hasRemaining()) return null;
            Frame frame = new Frame(type, flags, id, payload.array());
            payload = null;
            return frame;
        }

        @Override public void process0(AioSession session, Frame frame) {
            synchronized (H2cClient.this) {
                try { if (!closed) accept(frame); }
                catch (Exception e) { fail(e); session.close(); }
            }
        }

        @Override public void stateEvent0(AioSession session, StateMachineEnum state, Throwable error) {
            switch (state) {
                case NEW_SESSION:
                    synchronized (H2cClient.this) {
                        H2cClient.this.session = session;
                        try {
                            session.writeBuffer().write("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                            SettingsFrame settings = new SettingsFrame(0, false);
                            settings.setEnablePush(0);
                            settings.setMaxHeaderListSize(65536);
                            settings.writeTo(session.writeBuffer());
                            session.writeBuffer().flush();
                        } catch (Exception e) { fail(e); session.close(); }
                    }
                    break;
                case PROCESS_EXCEPTION:
                case DECODE_EXCEPTION:
                    fail(error == null ? new IOException("connection closed: " + state) : error);
                    session.close();
                    break;
                case SESSION_CLOSED:
                    fail(error == null ? new IOException("connection closed: " + state) : error);
                    break;
                default:
            }
        }
    }
}
