#!/usr/bin/env python3
"""Test the master Sender unchanged with the official SDK, with/without OkHttp.
A green job means the controls and compatibility inventory ran, not that replacement is ready.
"""
import argparse
import collections
import gzip
import http.server
import json
import os
import pathlib
import re
import socket
import ssl
import subprocess
import threading
import time
import urllib.request

SOURCE = '''package bench;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import io.opentelemetry.sdk.common.CompletableResultCode;
import java.util.concurrent.TimeUnit;
public class Probe {
    public static void main(String[] args) {
        OpenTelemetrySdk sdk = AutoConfiguredOpenTelemetrySdk.builder()
                .disableShutdownHook().build().getOpenTelemetrySdk();
        try {
            for (String name : args) {
                sdk.getTracer("compatibility").spanBuilder(name).startSpan().end();
                sdk.getMeter("compatibility").counterBuilder("compatibility.counter").build().add(1);
                CompletableResultCode trace = sdk.getSdkTracerProvider().forceFlush();
                trace.join(8, TimeUnit.SECONDS);
                CompletableResultCode metrics = sdk.getSdkMeterProvider().forceFlush();
                metrics.join(8, TimeUnit.SECONDS);
                System.out.println("FLUSH " + name + " trace=" + trace.isSuccess()
                        + " metrics=" + metrics.isSuccess());
            }
        } finally {
            sdk.close();
        }
    }
}
'''
POM = '''<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>
<groupId>bench</groupId><artifactId>sender-compatibility</artifactId><version>1</version>
<properties><maven.compiler.source>8</maven.compiler.source><maven.compiler.target>8</maven.compiler.target></properties>
<dependencies><dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-otlp-starter</artifactId>
<version>2.5.0</version>{exclusion}</dependency></dependencies>
<build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId><version>3.13.0</version></plugin></plugins></build>
</project>'''
EXCLUDE = '''<exclusions><exclusion><groupId>io.opentelemetry</groupId>
<artifactId>opentelemetry-exporter-sender-okhttp</artifactId></exclusion></exclusions>'''
SPI = "META-INF/services/io.opentelemetry.exporter.internal.http.HttpSenderProvider"
SCENARIOS = ("plain", "default_retry", "gzip", "headers", "https", "mtls", "grpc",
             "retry503", "retry429", "nonretry400", "timeout_recovery")


def emit(out, data):
    line = json.dumps(data, sort_keys=True)
    print("COMPATIBILITY " + line, flush=True)
    with (out / "results.jsonl").open("a") as f:
        f.write(line + "\n")


def fixture(out, sender):
    d = out / sender
    src = d / "src/main/java/bench"
    src.mkdir(parents=True)
    (src / "Probe.java").write_text(SOURCE)
    (d / "pom.xml").write_text(POM.replace("{exclusion}", EXCLUDE if sender == "feat" else ""))
    if sender == "feat":
        service = d / "src/main/resources" / SPI
        service.parent.mkdir(parents=True)
        service.write_text("tech.smartboot.feat.otlp.FeatHttpSenderProvider\n")
    with (d / "build.log").open("w") as log:
        subprocess.run(["mvn", "-B", "clean", "compile", "dependency:build-classpath",
                        "-Dmdep.includeScope=runtime", "-Dmdep.outputFile=target/cp.txt",
                        "dependency:tree", "-Dscope=runtime", "-DoutputFile=target/tree.txt"],
                       cwd=d, stdout=log, stderr=subprocess.STDOUT, check=True)
    jars = (d / "target/cp.txt").read_text().strip().split(os.pathsep)
    if sender == "feat" and any(pathlib.Path(j).name.startswith(("okhttp-", "okio-", "opentelemetry-exporter-sender-okhttp")) for j in jars):
        raise RuntimeError("OkHttp remains in replacement fixture")
    return os.pathsep.join([str(d / "target/classes")] + jars)


class Receiver(http.server.ThreadingHTTPServer):
    daemon_threads = True
    def __init__(self, scenario):
        super().__init__(("127.0.0.1", 0), Handler)
        self.scenario = scenario
        self.events = []
        self.lock = threading.Lock()
        self.attempts = collections.Counter()


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *_):
        pass

    def do_POST(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            chunks = []
            while True:
                n = int(self.rfile.readline().split(b";", 1)[0].strip(), 16)
                if n == 0:
                    while self.rfile.readline().strip():
                        pass
                    break
                chunks.append(self.rfile.read(n))
                self.rfile.read(2)
            raw = b"".join(chunks)
        else:
            raw = self.rfile.read(int(self.headers.get("Content-Length", "0")))
        encoding = self.headers.get("Content-Encoding", "")
        data = gzip.decompress(raw) if encoding == "gzip" else raw
        with self.server.lock:
            self.server.attempts[self.path] += 1
            first = self.server.attempts[self.path] == 1
        scenario = self.server.scenario
        code = 200
        if scenario in ("retry503", "retry429") and first:
            code = int(scenario[-3:])
        elif scenario == "nonretry400":
            code = 400
        elif scenario == "timeout_recovery" and self.path == "/v1/traces" and first:
            time.sleep(1.8)
        valid = bool(data) and self.headers.get("Content-Type") == "application/x-protobuf"
        if scenario == "headers":
            valid = valid and self.headers.get("Authorization") == "Bearer probe-token"
        if scenario == "gzip":
            valid = valid and encoding == "gzip"
        if not valid:
            code = 400
        event = dict(path=self.path, status=code, valid=valid, gzip=encoding == "gzip",
                     authorization=self.headers.get("Authorization") == "Bearer probe-token",
                     first_span=b"probe-first" in data, second_span=b"probe-second" in data,
                     metric=b"compatibility.counter" in data, raw_size=len(raw))
        with self.server.lock:
            self.server.events.append(event)
        try:
            self.send_response(code)
            self.send_header("Content-Length", "0")
            self.send_header("Content-Type", "application/x-protobuf")
            if code in (429, 503):
                self.send_header("Retry-After", "0")
            self.end_headers()
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            pass


def certs(out):
    def run(*cmd):
        subprocess.run(cmd, cwd=out, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
    run("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2",
        "-subj", "/CN=local-probe", "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1",
        "-keyout", "server.key", "-out", "server.pem")
    run("openssl", "req", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=probe-client",
        "-keyout", "client.key", "-out", "client.csr")
    run("openssl", "x509", "-req", "-in", "client.csr", "-CA", "server.pem", "-CAkey", "server.key",
        "-CAcreateserial", "-days", "2", "-out", "client.pem")
    return out


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def snapshot(port):
    data = urllib.request.build_opener(urllib.request.ProxyHandler({})).open(
        f"http://127.0.0.1:{port}/metrics", timeout=2).read().decode()
    result = {}
    for key in ("accepted_spans", "accepted_metric_points", "refused_spans", "refused_metric_points"):
        result[key] = sum(float(m[1]) for line in data.splitlines()
                          if (m := re.match(r"^otelcol_receiver_" + key + r"(?:_total)?(?:\{.*\})?\s+([0-9.eE+\-]+)", line)))
    return result


def collector(out, executable):
    grpc, metrics = free_port(), free_port()
    while metrics == grpc:
        metrics = free_port()
    config = out / "grpc-collector.yml"
    config.write_text(f"""receivers:
  otlp:
    protocols:
      grpc:
        endpoint: 127.0.0.1:{grpc}
exporters:
  nop:
service:
  telemetry:
    metrics:
      readers:
        - pull:
            exporter:
              prometheus:
                host: 127.0.0.1
                port: {metrics}
  pipelines:
    traces:
      receivers: [otlp]
      exporters: [nop]
    metrics:
      receivers: [otlp]
      exporters: [nop]
""")
    log = (out / "collector.log").open("w")
    proc = subprocess.Popen([executable, "--config", str(config)], stdout=log, stderr=subprocess.STDOUT)
    for _ in range(100):
        try:
            snapshot(metrics)
            return proc, log, grpc, metrics
        except OSError:
            if proc.poll() is not None:
                break
            time.sleep(.1)
    proc.terminate()
    proc.wait()
    log.close()
    raise RuntimeError("gRPC Collector not ready")


def run_probe(out, cp, sender, scenario, grpc, collector_metrics):
    label = sender + "-" + scenario
    server = None
    thread = None
    props = {
        "otel.traces.exporter": "otlp", "otel.metrics.exporter": "otlp", "otel.logs.exporter": "none",
        "otel.traces.sampler": "always_on", "otel.bsp.schedule.delay": "60000",
        "otel.metric.export.interval": "60000", "otel.exporter.otlp.protocol": "http/protobuf",
        "otel.exporter.otlp.timeout": "6000",
    }
    if scenario not in ("default_retry", "retry503", "retry429", "nonretry400"):
        props["otel.java.exporter.otlp.retry.disabled"] = "true"
    if scenario == "grpc":
        props["otel.exporter.otlp.protocol"] = "grpc"
        props["otel.exporter.otlp.endpoint"] = f"http://127.0.0.1:{grpc}"
        before = snapshot(collector_metrics)
    else:
        server = Receiver(scenario)
        scheme = "http"
        if scenario in ("https", "mtls"):
            scheme = "https"
            ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            ctx.load_cert_chain(out / "server.pem", out / "server.key")
            props["otel.exporter.otlp.certificate"] = str(out / "server.pem")
            if scenario == "mtls":
                ctx.load_verify_locations(out / "server.pem")
                ctx.verify_mode = ssl.CERT_REQUIRED
                props["otel.exporter.otlp.client.key"] = str(out / "client.key")
                props["otel.exporter.otlp.client.certificate"] = str(out / "client.pem")
            server.socket = ctx.wrap_socket(server.socket, server_side=True)
        props["otel.exporter.otlp.endpoint"] = f"{scheme}://127.0.0.1:{server.server_port}"
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
    if scenario == "gzip":
        props["otel.exporter.otlp.compression"] = "gzip"
    if scenario == "headers":
        props["otel.exporter.otlp.headers"] = "Authorization=Bearer%20probe-token"
    if scenario == "timeout_recovery":
        props["otel.exporter.otlp.timeout"] = "700"
    cmd = ["java"] + [f"-D{k}={v}" for k, v in props.items()] + ["-cp", cp, "bench.Probe", "probe-first"]
    if scenario == "timeout_recovery":
        cmd.append("probe-second")
    env = {k: v for k, v in os.environ.items() if not k.startswith("OTEL_")}
    start = time.monotonic()
    try:
        result = subprocess.run(cmd, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=35)
        log = result.stdout
        rc = result.returncode
    except subprocess.TimeoutExpired as e:
        log = (e.stdout or b"").decode(errors="replace") if isinstance(e.stdout, bytes) else e.stdout or ""
        rc = "timeout"
    finally:
        if server:
            server.shutdown()
            server.server_close()
            thread.join(timeout=2)
    (out / f"{label}.log").write_text(log)
    if scenario == "grpc":
        time.sleep(1)
        after = snapshot(collector_metrics)
        counts = {key: after[key] - before[key] for key in before}
        passed = rc == 0 and counts["accepted_spans"] >= 1 and counts["accepted_metric_points"] >= 1
        detail = dict(collector=counts)
    else:
        with server.lock:
            events = list(server.events)
            attempts = dict(server.attempts)
        traces = [e for e in events if e["path"] == "/v1/traces" and e["status"] == 200 and e["valid"]]
        metrics = [e for e in events if e["path"] == "/v1/metrics" and e["status"] == 200 and e["valid"]]
        passed = rc == 0 and any(e["first_span"] for e in traces) and any(e["metric"] for e in metrics)
        if scenario in ("retry503", "retry429"):
            passed = passed and any(e["status"] == int(scenario[-3:]) for e in events
                                    if e["path"] == "/v1/traces") and attempts.get("/v1/traces", 0) >= 2
        elif scenario == "nonretry400":
            passed = rc == 0 and attempts.get("/v1/traces") == 1 and not traces and not metrics
        elif scenario == "timeout_recovery":
            passed = rc == 0 and any(e["second_span"] for e in traces) and any(e["metric"] for e in metrics)
        detail = dict(attempts=attempts, events=events)
    # Failures are evidence, not silently filtered out. Controls must work.
    refusal = next((line.strip() for line in log.splitlines()
                    if "Benchmark requires plain HTTP" in line or "No GrpcSenderProvider" in line), None)
    return dict(type="scenario", sender=sender, scenario=scenario, compatible=bool(passed),
                process_exit=rc, elapsed_s=round(time.monotonic()-start, 2), refusal=refusal,
                flush=[line for line in log.splitlines() if line.startswith("FLUSH ")], **detail)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=pathlib.Path, required=True)
    ap.add_argument("--collector", required=True)
    args = ap.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    (out / "results.jsonl").write_text("")
    certs(out)
    proc, log, grpc, metrics = collector(out, args.collector)
    rows = []
    try:
        for sender in ("okhttp", "feat"):
            cp = fixture(out, sender)
            for scenario in SCENARIOS:
                row = run_probe(out, cp, sender, scenario, grpc, metrics)
                emit(out, row)
                rows.append(row)
        controls = [r["scenario"] for r in rows if r["sender"] == "okhttp" and not r["compatible"]]
        gaps = [r["scenario"] for r in rows if r["sender"] == "feat" and not r["compatible"]]
        emit(out, dict(type="checks", failed_controls=controls, replacement_gaps=gaps,
                       replacement_ready=not (controls or gaps)))
        if controls:
            raise SystemExit(2)
    finally:
        proc.terminate()
        proc.wait(timeout=10)
        log.close()


if __name__ == "__main__":
    main()
