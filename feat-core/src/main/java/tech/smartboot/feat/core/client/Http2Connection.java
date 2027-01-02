package tech.smartboot.feat.core.client;

import io.github.smartboot.socket.AbstractMessageProcessor;
import io.github.smartboot.socket.Protocol;
import io.github.smartboot.socket.StateMachineEnum;
import io.github.smartboot.socket.transport.AioQuickClient;
import io.github.smartboot.socket.transport.AioSession;
import io.github.smartboot.socket.transport.WriteBuffer;
import tech.smartboot.feat.core.client.impl.HttpRequestImpl;
import tech.smartboot.feat.core.client.impl.HttpResponseImpl;
import tech.smartboot.feat.core.common.HttpProtocol;
import tech.smartboot.feat.core.common.HeaderValue;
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

/** Experimental prior-knowledge h2c connection: one socket, bounded finite requests. */
final class Http2Connection implements AutoCloseable {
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
    private final List<HeaderValue> headerBlock = new ArrayList<>();

    Http2Connection(HttpOptions options, String authority) throws Exception {
        this.authority = authority;
        Processor processor = new Processor();
        client = new AioQuickClient(options.getHost(), options.getPort(), processor, processor);
        client.setReadBufferSize(options.h2ReadBufferSize());
        client.connectTimeout(options.h2ConnectTimeout());
        try {
            if (options.h2Group() == null) client.start();
            else client.start(options.h2Group());
            ready.get(options.h2ConnectTimeout(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            client.shutdown();
            throw e;
        }
    }

    private static final class Stream {
        final int id;
        final HttpRestImpl rest;
        final HttpResponseImpl response;
        final byte[] body;
        int offset, received, receiveWindow = WINDOW;
        long sendWindow;
        boolean sentEnd;
        Stream(int id, HttpRestImpl rest, byte[] body, long window) {
            this.id = id; this.rest = rest; this.body = body; sendWindow = window;
            response = rest.getResponse();
        }
    }

    synchronized void submit(HttpRestImpl rest, byte[] body) throws IOException {
        if (closed || draining || !ready.isDone() || ready.isCompletedExceptionally())
            throw new IOException("HTTP/2 connection unavailable");
        if (streams.size() >= Math.min(16, peerConcurrent) || body.length > LIMIT || nextId <= 0)
            throw new IOException("HTTP/2 experimental stream/body limit reached");
        if (rest.getCompletableFuture().isDone()) return;
        HttpRequestImpl req = rest.getRequest();
        if (!req.getUri().startsWith("/")) throw new IOException("HTTP/2 requires origin-form URI");
        if (req.getContentLength() >= 0 && req.getContentLength() != body.length)
            throw new IOException("content-length does not match request body");
        List<HeaderValue> headers = new ArrayList<>();
        headers.add(new HeaderValue(":method", req.getMethod()));
        headers.add(new HeaderValue(":scheme", "http"));
        headers.add(new HeaderValue(":authority", authority));
        headers.add(new HeaderValue(":path", req.getUri()));
        headers.add(new HeaderValue("content-length", Integer.toString(body.length)));
        if (req.getContentType() != null) headers.add(new HeaderValue("content-type", req.getContentType()));
        for (String key : req.getHeaderNames()) {
            String name = key.toLowerCase(Locale.ROOT);
            // Existing callers may request keep-alive; HTTP/2 itself manages persistence.
            if ("host".equals(name) || "connection".equals(name) || "keep-alive".equals(name)) continue;
            if (name.startsWith(":") || Arrays.asList("transfer-encoding", "upgrade", "proxy-connection").contains(name))
                throw new IOException("unsupported HTTP/2 header " + name);
            for (String value : req.getHeaders(key)) {
                if ("te".equals(name) && !"trailers".equalsIgnoreCase(value))
                    throw new IOException("invalid HTTP/2 TE");
                headers.add(new HeaderValue(name, value));
            }
        }
        int size = 0;
        for (HeaderValue h : headers) size += h.getName().length() + h.getValue().length() + 32;
        if (size > peerHeaders) throw new IOException("request header limit");
        int id = nextId;
        nextId += 2;
        Stream stream = new Stream(id, rest, body, peerInitial);
        streams.put(id, stream);
        rest.getCompletableFuture().whenComplete((response, cause) -> {
            if (rest.getCompletableFuture().isCancelled()) cancel(id);
        });
        try {
            writeHeaders(id, headers, body.length == 0);
            stream.sentEnd = body.length == 0;
            pump();
            session.writeBuffer().flush();
        } catch (Exception e) {
            fail(e);
            session.close();
            throw new IOException(e);
        }
    }

    private void writeHeaders(int id, List<HeaderValue> headers, boolean end) throws IOException {
        ByteArrayOutputStream block = new ByteArrayOutputStream();
        ByteBuffer buffer = ByteBuffer.allocate(1024);
        for (HeaderValue header : headers) {
            String name = header.getName();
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
                if (n <= 0) continue;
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
        if (s.response.statusCode() < 200) throw new IOException("missing final response status");
        if (!s.sentEnd) writeControl(RST, 0, s.id, ByteBuffer.allocate(4).putInt(8).array());
        streams.remove(s.id);
        try {
            s.response.onHttp2Data(new byte[0], true);
            s.rest.getCompletableFuture().complete(s.response);
        } catch (Exception error) {
            s.rest.getCompletableFuture().completeExceptionally(error);
        }
    }

    private void streamFailure(Stream s, Exception error) throws IOException {
        streams.remove(s.id);
        writeControl(RST, 0, s.id, ByteBuffer.allocate(4).putInt(8).array());
        s.rest.getCompletableFuture().completeExceptionally(error);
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
                    headerBlock.clear();
                    // Normalize padding/priority locally: the shared HEADERS decoder is incomplete for padded input.
                    int pad = (f.flags & PADDED) == 0 ? 0 : p.get() & 0xff;
                    if ((f.flags & PRIORITY) != 0) p.position(p.position() + 5);
                    if (pad > p.remaining()) throw new IOException("invalid header padding");
                    p.limit(p.limit() - pad);
                    HeadersFrame frame = new HeadersFrame(f.id, f.flags & ~(PADDED | PRIORITY), p.remaining());
                    if (!frame.decode(p)) throw new IOException("incomplete HEADERS");
                    p = frame.getFragment();
                }
                boolean last = (f.flags & END_HEADERS) != 0;
                decoder.decode(p, last, (name, value) -> {
                    headerBytes += name.length() + value.length() + 32;
                    if (headerBytes > 65536) throw new IllegalStateException("response header limit");
                    if (s != null) headerBlock.add(new HeaderValue(name.toString(), value.toString()));
                });
                if (last) {
                    continuationId = 0;
                    if (s != null && streams.containsKey(s.id)) {
                        try {
                            if (s.response.statusCode() < 200) {
                                int status = 0;
                                for (HeaderValue h : headerBlock) {
                                    if (":status".equals(h.getName())) status = Integer.parseInt(h.getValue());
                                }
                                if (status < 100) throw new IOException("missing :status");
                                if (status >= 200) {
                                    s.response.setStatus(status);
                                    for (HeaderValue h : headerBlock) {
                                        if (!h.getName().startsWith(":")) s.response.setHeader(h.getName(), h.getValue());
                                    }
                                    s.response.onHttp2Headers();
                                }
                            } else {
                                for (HeaderValue h : headerBlock) s.response.addHttp2Trailer(h.getName(), h.getValue());
                            }
                            if (continuationEnd && streams.containsKey(s.id)) finish(s);
                        } catch (Exception e) {
                            streamFailure(s, e);
                        }
                    }
                    headerBlock.clear();
                }
                break;
            case DATA:
                if (f.id == 0) throw new IOException("DATA on connection");
                int length = p.remaining();
                receiveWindow -= length;
                if (receiveWindow < 0) throw new IOException("connection receive window exhausted");
                Stream stream = streams.get(f.id);
                if (stream != null) {
                    if (stream.response.statusCode() < 200) throw new IOException("DATA before final headers");
                    stream.receiveWindow -= length;
                    if (stream.receiveWindow < 0) throw new IOException("stream receive window exhausted");
                    int pad = (f.flags & PADDED) == 0 ? 0 : p.get() & 0xff;
                    if (pad > p.remaining()) throw new IOException("invalid DATA padding");
                    p.limit(p.limit() - pad);
                    if (stream.received + p.remaining() > LIMIT) {
                        streamFailure(stream, new IOException("response body limit"));
                    } else if (p.hasRemaining()) {
                        DataFrame data = new DataFrame(f.id, f.flags & ~PADDED, p.remaining());
                        if (!data.decode(p)) throw new IOException("incomplete DATA");
                        byte[] content = data.getData();
                        stream.received += content.length;
                        try { stream.response.onHttp2Data(content, false); }
                        catch (Exception e) { streamFailure(stream, e); }
                    }
                    if (length > 0 && streams.containsKey(f.id)) {
                        update(f.id, length);
                        stream.receiveWindow += length;
                    }
                    if ((f.flags & END) != 0 && streams.containsKey(f.id)) finish(stream);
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
                }
                break;
            case RST:
                if (f.id == 0 || p.remaining() != 4) throw new IOException("invalid RST_STREAM");
                ResetStreamFrame reset = new ResetStreamFrame(f.id, f.flags, 4);
                reset.decode(p);
                Stream aborted = streams.remove(f.id);
                if (aborted != null) aborted.rest.getCompletableFuture().completeExceptionally(new IOException("RST_STREAM " + reset.getErrorCode()));
                break;
            case GOAWAY:
                if (f.id != 0 || p.remaining() < 8) throw new IOException("invalid GOAWAY");
                GoAwayFrame go = new GoAwayFrame(0, f.flags, p.remaining());
                go.decode(p);
                draining = true;
                for (Stream active : new ArrayList<>(streams.values())) {
                    if (active.id > (go.getLastStream() & 0x7fffffff)) {
                        streams.remove(active.id);
                        active.rest.getCompletableFuture().completeExceptionally(new IOException("GOAWAY: stream not processed"));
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
        for (Stream s : active) s.rest.getCompletableFuture().completeExceptionally(cause);
    }

    @Override public void close() {
        fail(new IOException("client closed"));
        client.shutdown();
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
            synchronized (Http2Connection.this) {
                try { if (!closed) accept(frame); }
                catch (Exception e) { fail(e); session.close(); }
            }
        }

        @Override public void stateEvent0(AioSession session, StateMachineEnum state, Throwable error) {
            switch (state) {
                case NEW_SESSION:
                    synchronized (Http2Connection.this) {
                        Http2Connection.this.session = session;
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
