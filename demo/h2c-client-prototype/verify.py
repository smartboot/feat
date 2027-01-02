#!/usr/bin/env python3
"""Independent hyper-h2 server validates the Java prototype, without using Feat Server."""
import argparse
import collections
import json
import pathlib
import socket
import subprocess
import threading
import time
import traceback

import h2.config
import h2.connection
import h2.events
import h2.settings


def serve(listener, stats, errors):
    try:
        sock, _ = listener.accept()
        with sock:
            sock.settimeout(25)
            h = h2.connection.H2Connection(config=h2.config.H2Configuration(client_side=False, header_encoding="utf-8"))
            h.initiate_connection()
            h.update_settings({h2.settings.SettingCodes.INITIAL_WINDOW_SIZE: 8192,
                               h2.settings.SettingCodes.MAX_CONCURRENT_STREAMS: 8})
            h.ping(b"featping")
            requests, pending = {}, {}
            paths = {}
            completed = set()
            stats["connections"] += 1

            def flush():
                data = h.data_to_send()
                # Deliberately vary segmentation of TCP writes, including frame headers.
                for off in range(0, len(data), 1301):
                    sock.sendall(data[off:off + 1301])

            def send_response(stream, body=b"", trailer=False, status="200", extra=None):
                headers = [(":status", status), ("content-length", str(len(body)))]
                if extra:
                    headers += extra
                h.send_headers(stream, headers, end_stream=not body and not trailer)
                if body or trailer:
                    pending[stream] = [body, 0, trailer]

            def pump():
                for sid, (body, off, trailer) in list(pending.items()):
                    while off < len(body):
                        n = min(len(body) - off, h.local_flow_control_window(sid), h.max_outbound_frame_size)
                        if n <= 0:
                            stats["server_blocked"] += 1
                            break
                        off2 = off + n
                        h.send_data(sid, body[off:off2], end_stream=off2 == len(body) and not trailer)
                        stats["response_data_frames"] += 1
                        off = off2
                    if off == len(body):
                        if trailer:
                            h.send_headers(sid, [("x-result", "ok")], end_stream=True)
                        del pending[sid]
                    else:
                        pending[sid][1] = off

            flush()
            while True:
                data = sock.recv(997)
                if not data:
                    break
                for event in h.receive_data(data):
                    if isinstance(event, h2.events.RequestReceived):
                        hdr = dict(event.headers)
                        path = hdr[":path"]
                        requests[event.stream_id] = [hdr, bytearray()]
                        paths[path] = event.stream_id
                        stats["requests"].append([path, event.stream_id])
                        assert hdr[":scheme"] == "http"
                        assert hdr["x-default"] == "feat"
                        if path == "/echo":
                            assert [v for k, v in event.headers if k == "x-repeat"] == ["one", "two"]
                        assert hdr[":authority"].startswith("127.0.0.1:")
                        assert event.stream_id % 2 == 1
                    elif isinstance(event, h2.events.DataReceived):
                        requests[event.stream_id][1].extend(event.data)
                        stats["request_data_frames"] += 1
                        stats["request_bytes"] += len(event.data)
                        h.acknowledge_received_data(event.flow_controlled_length, event.stream_id)
                    elif isinstance(event, h2.events.WindowUpdated):
                        if event.stream_id == 0:
                            stats["connection_window_updates"] += 1
                        else:
                            stats["stream_window_updates"] += 1
                    elif isinstance(event, h2.events.PingAckReceived):
                        assert event.ping_data == b"featping"
                        stats["ping_acks"] += 1
                    elif isinstance(event, h2.events.StreamReset):
                        stats["resets"].append([event.stream_id, int(event.error_code)])
                        pending.pop(event.stream_id, None)
                    elif isinstance(event, h2.events.StreamEnded):
                        sid = event.stream_id
                        hdr, body = requests[sid]
                        path = hdr[":path"]
                        completed.add(path)
                        if path in ("/slow", "/fast"):
                            if {"/slow", "/fast"} <= completed:
                                # Neither response is sent until two independent requests are open.
                                stats["multiplexed"] = True
                                send_response(paths["/fast"], b"fast")
                                pump()
                                flush()
                                time.sleep(.15)
                                send_response(paths["/slow"], b"slow")
                        elif path == "/echo":
                            assert hdr[":method"] == "POST"
                            assert int(hdr["content-length"]) == len(body) == 256 * 1024 + 17
                            assert bytes(body) == bytes((i * 31 + 7) & 255 for i in range(len(body)))
                            send_response(sid, bytes(body), trailer=True)
                        elif path == "/headers":
                            assert hdr["x-probe"] == "~" * 25000
                            send_response(sid, extra=[("x-large", "~" * 25000), ("x-repeat", "one"), ("x-repeat", "two")])
                        elif path == "/empty":
                            send_response(sid, status="204")
                        elif path == "/reset":
                            h.reset_stream(sid, error_code=8)
                        elif path == "/cancel":
                            pass
                        elif path == "/after":
                            send_response(sid, b"after")
                        else:
                            raise AssertionError("unexpected route " + path)
                pump()
                flush()
    except Exception:
        errors.append(traceback.format_exc())
    finally:
        listener.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--classpath", required=True)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    stats = dict(connections=0, requests=[], request_bytes=0, request_data_frames=0,
                 response_data_frames=0, server_blocked=0, connection_window_updates=0,
                 stream_window_updates=0, ping_acks=0, multiplexed=False, resets=[])
    errors = []
    listener = socket.socket()
    listener.bind(("127.0.0.1", 0))
    listener.listen(1)
    listener.settimeout(30)
    port = listener.getsockname()[1]
    thread = threading.Thread(target=serve, args=(listener, stats, errors), daemon=True)
    thread.start()
    try:
        result = subprocess.run(["java", "-cp", args.classpath, "bench.h2c.H2cClient", str(port)],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=75)
        (args.out / "client.log").write_text(result.stdout)
        print(result.stdout, flush=True)
    finally:
        thread.join(10)
    print("H2C_SERVER " + json.dumps(stats, sort_keys=True), flush=True)
    (args.out / "server.json").write_text(json.dumps(dict(stats=stats, errors=errors), indent=2))
    if errors:
        raise RuntimeError("\n".join(errors))
    assert not thread.is_alive(), "connection did not close"
    assert result.returncode == 0 and "H2C_RESULT " in result.stdout, "client failed"
    assert stats["connections"] == 1 and stats["multiplexed"]
    ids = [sid for _, sid in stats["requests"]]
    assert ids == list(range(1, 2 * len(ids), 2)), ids
    assert stats["request_bytes"] == 256 * 1024 + 17
    assert stats["request_data_frames"] > 16 and stats["response_data_frames"] > 16
    assert stats["server_blocked"] > 0 and stats["connection_window_updates"] > 0 and stats["stream_window_updates"] > 0
    assert stats["ping_acks"] >= 1
    assert [dict(stats["requests"])["/cancel"], 8] in stats["resets"]
    print("H2C_CHECKS passed", flush=True)


if __name__ == "__main__":
    main()
