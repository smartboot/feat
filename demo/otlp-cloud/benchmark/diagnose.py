#!/usr/bin/env python3
"""Diagnostic-only replication of production validation against unchanged Feat."""
import argparse
import collections
import json
import os
import pathlib
import re
import shutil
import signal
import subprocess
import time
from urllib.parse import urlparse
import benchmark as b
import production as p

HERE = pathlib.Path(__file__).resolve().parent

def emit(out, record):
    print("DIAGNOSIS " + json.dumps(record, sort_keys=True), flush=True)
    with (out / "diagnosis.jsonl").open("a") as f:
        f.write(json.dumps(record, sort_keys=True) + "\n")

def fixture(out, mode):
    src = out / "fixture/src/main/java/bench"
    resources = out / "fixture/src/main/resources"
    src.mkdir(parents=True, exist_ok=True)
    services = resources / "META-INF/services"
    services.mkdir(parents=True, exist_ok=True)
    source = b.SOURCE if mode == "sync" else b.ASYNC_SOURCE
    if mode == "inline":
        source = source.replace("CompletableFuture.runAsync(() -> r.complete(RestResult.ok(\"ok\")));",
                                "r.complete(RestResult.ok(\"ok\"));")
        assert "CompletableFuture.runAsync" not in source
    source = source.replace("public static void main(String[] args) {",
                            "public static void main(String[] args) {\n        SpanProbe.start();")
    (src / "App.java").write_text(source)
    shutil.copyfile(HERE / "SpanProbe.java", src / "SpanProbe.java")
    (services / "io.opentelemetry.sdk.autoconfigure.spi.AutoConfigurationCustomizerProvider").write_text("bench.SpanProbe\n")
    dep = '<dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-otlp-starter</artifactId><version>${feat.version}</version></dependency>'
    (out / "fixture/pom.xml").write_text(b.POM.replace("{starter}", dep))
    for name in ("feat", "feat-dev", "feat-prod"):
        enabled = str(name == "feat-prod").lower()
        (resources / (name + ".yml")).write_text(f"feat:\n  observability:\n    otlp:\n      enabled: {enabled}\n      traces: true\n      metrics: true\n")
    with (out / "build.log").open("w") as log:
        proc = subprocess.run(["mvn", "-B", "clean", "compile", "dependency:build-classpath",
            "-Dmdep.includeScope=runtime", "-Dmdep.outputFile=target/cp.txt"],
            cwd=out / "fixture", stdout=log, stderr=subprocess.STDOUT)
    if proc.returncode:
        print((out / "build.log").read_text()[-6000:], flush=True)
        raise RuntimeError("fixture compile failed")
    return str(out / "fixture/target/classes") + os.pathsep + (out / "fixture/target/cp.txt").read_text().strip()

def snapshot(log, control, tag):
    control.write_text(tag)
    deadline = time.monotonic() + 50
    while time.monotonic() < deadline:
        for line in reversed(log.read_text().splitlines()):
            if line.startswith("DIAG "):
                row = json.loads(line[5:])
                if row["tag"] == tag:
                    return row
        time.sleep(.25)
    raise RuntimeError("no diagnostic boundary: " + tag)

def jcmd(out, app, label, *args):
    with (out / (label + ".txt")).open("w") as f:
        result = subprocess.run(["jcmd", str(app.pid), *args], stdout=f, stderr=subprocess.STDOUT, timeout=90)
    if result.returncode:
        raise RuntimeError("jcmd failed: " + label)

def hist_growth(out):
    def entries(path):
        result = {}
        for line in path.read_text().splitlines():
            match = re.match(r"^\s*\d+:\s+(\d+)\s+(\d+)\s+(.*)$", line)
            if match:
                result[match[3]] = (int(match[1]), int(match[2]))
        return result
    before, after = entries(out / "before.hist.txt"), entries(out / "after.hist.txt")
    diff = [(k, v[0] - before.get(k,(0,0))[0], v[1]-before.get(k,(0,0))[1]) for k,v in after.items()]
    return dict(before_bytes=sum(x[1] for x in before.values()), after_bytes=sum(x[1] for x in after.values()),
                top_growth=sorted(diff,key=lambda x:x[2],reverse=True)[:20])

def capture_start(out, port):
    f = (out / "tcp-close.log").open("w")
    proc = subprocess.Popen(["sudo", "-n", "tcpdump", "-n", "-tt", "-l", "-i", "lo", "-s", "96",
        f"tcp port {port} and (tcp[13] & 5 != 0)"], stdout=f, stderr=subprocess.STDOUT)
    time.sleep(.5)
    if proc.poll() is not None:
        f.close()
        raise RuntimeError("tcpdump failed")
    return proc, f

def capture_stop(proc, f):
    if proc.poll() is None:
        subprocess.run(["sudo", "-n", "kill", "-INT", str(proc.pid)], check=False, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            proc.terminate()
            proc.wait(timeout=5)
    f.close()

def tcp_summary(out, port, start, dur):
    # First FIN/RST per client port, before the final two seconds (wrk closes its sockets when ending).
    peers = {}
    packets = collections.Counter()
    for line in (out / "tcp-close.log").read_text().splitlines():
        m = re.match(r"^(\d+\.\d+) IP 127\.0\.0\.1\.(\d+) > 127\.0\.0\.1\.(\d+): Flags \[([^\]]+)\]", line)
        if not m:
            continue
        ts, src,dst,flags = float(m[1]), int(m[2]), int(m[3]),m[4]
        if ts < start or ts > start + dur - 2:
            continue
        role = "server" if src == port else "client"
        peer = dst if role == "server" else src
        kind = "RST" if "R" in flags else "FIN"
        packets[role + "_" + kind] += 1
        peers.setdefault(peer, (role, kind))
    return dict(packets=dict(packets), first_close=dict(collections.Counter("_".join(v) for v in peers.values())))

def run_case(root, collector, cp, mode, label, enabled, batch, seconds, server, client, concurrency, diagnostics=True):
    out = root / label
    out.mkdir(parents=True, exist_ok=True)
    (out / "percentiles.lua").write_text(b.LUA)
    control = out / "control"
    port = b.port()
    url = f"http://127.0.0.1:{port}/probe"
    gc = out / "jvm.gc.log"
    log = out / "server.log"
    env = {k:v for k,v in os.environ.items() if not k.startswith("OTEL_")}
    exporter = "otlp" if enabled else "none"
    cmd = ["java", "-Xms256m", "-Xmx256m", f"-XX:ActiveProcessorCount={len(server)}",
        f"-Xlog:gc:file={gc}", f"-Dfeat.profiles.active={'prod' if enabled else 'dev'}",
        f"-Ddiag.control={control}", f"-Ddiag.span={str(enabled and diagnostics).lower()}",
        "-Dotel.service.name=cloud-root-cause",
        f"-Dotel.traces.exporter={exporter}", f"-Dotel.metrics.exporter={exporter}",
        "-Dotel.exporter.otlp.protocol=http/protobuf", f"-Dotel.exporter.otlp.endpoint={collector.endpoint}",
        "-Dotel.traces.sampler=parentbased_always_on", "-Dotel.bsp.max.queue.size=65536",
        f"-Dotel.bsp.max.export.batch.size={batch}", "-Dotel.bsp.schedule.delay=200",
        "-Dotel.metric.export.interval=1000", "-Dotel.exporter.otlp.timeout=1000"]
    if mode == "pool":
        cmd += ["-Djava.util.concurrent.ForkJoinPool.common.parallelism=2"]
    cmd += ["-cp", cp, "bench.App", str(port)]
    with log.open("w") as stream:
        app = subprocess.Popen(p.pin(server, cmd), stdout=stream, stderr=subprocess.STDOUT, env=env)
        try:
            b.ready(url, app, b"ok" if mode == "sync" else b'"data":"ok"')
            p.warm(app, url, client, concurrency, 10)
            if mode != "sync":
                # Heap inspection before/after, never during the throughput window.
                jcmd(out, app, "before.hist", "GC.class_histogram")
                jcmd(out, app, "before.threads", "Thread.print")
            before = snapshot(log, control, "begin")
            collector_before = collector.snapshot()
            if mode != "sync":
                cap, cap_file = capture_start(out, port)
            epoch = time.time()
            try:
                row = p.measure(out, app, url, gc, collector, client, label,
                    f"enabled-export-{batch}" if enabled else "disabled", concurrency, seconds, "diagnostic")
            finally:
                if mode != "sync":
                    capture_stop(cap, cap_file)
            after = snapshot(log, control, "end")
            collector_after = collector.snapshot()
            if mode != "sync":
                jcmd(out, app, "after.hist", "GC.class_histogram")
                jcmd(out, app, "after.threads", "Thread.print")
                # Retained objects and roots after full GC; gzip avoids excessive artifact size.
                jcmd(out, app, "heap.dump", "GC.heap_dump", "-gz=1", str(out / "heap.hprof.gz"))
            samples = [json.loads(x[5:]) for x in log.read_text().splitlines() if x.startswith("DIAG ")]
            measurement_samples = [x for x in samples if before["epoch_ms"] <= x["epoch_ms"] <= after["epoch_ms"]]
            keys = ("started","ended","attempted","succeeded","failed","batches","export_nanos","threads_started")
            diff = {k: after[k]-before[k] for k in keys}
            if after["dropped"] >= 0:
                diff["sdk_dropped"] = after["dropped"] - max(0, before["dropped"])
            if after["processed"] >= 0:
                diff["sdk_processed_success"] = after["processed"] - max(0, before["processed"])
            diff["queue_peak_sampled"] = max(x["queue"] for x in measurement_samples)
            result = dict(type="case", label=label, mode=mode, enabled=enabled, batch=batch,
                instrumented=enabled and diagnostics, duration=seconds, concurrency=concurrency, row=row,
                before=before, after=after, delta=diff, collector=p.delta(collector_before,collector_after))
            if mode != "sync":
                result["tcp_close"] = tcp_summary(out, port, epoch, row["seconds"])
                result["histogram"] = hist_growth(out)
            emit(root, result)
            if enabled and diagnostics:
                if not after["bsp"] or not after["sdk_metric"] or not after["flush_success"]:
                    raise RuntimeError("diagnostic counter/flush unavailable: " + label)
                if diff["ended"] < 1000 or diff["attempted"] < 1000:
                    raise RuntimeError("diagnostic boundary counters not populated: " + label)
        finally:
            b.stop(app)

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--collector", required=True)
    parser.add_argument("--suite", choices=["async","span"], required=True)
    args = parser.parse_args()
    root = args.out.resolve()
    root.mkdir(parents=True, exist_ok=True)
    server, client, col = p.cpu_layout()
    if len(server) != 2 or not client or not col:
        raise RuntimeError("requires at least four CPUs; same two-app-CPU layout as original")
    emit(root, dict(type="environment", suite=args.suite, server=server, client=client, collector=col,
        baseline="8bfda0c2589e9ddb5f67e763535baa720f36278f",
        heap_mib=256, queue=65536, protocol="http/protobuf", seconds="see cases"))
    collector = p.Collector(root, col, args.collector)
    collector.start()
    try:
        if args.suite == "async":
            # Same JVM/app affinity, same wrk concurrency and handler; only common-pool parallelism varies.
            common = fixture(root / "common-source", "common")
            inline = fixture(root / "inline-source", "inline")
            run_case(root, collector, common, "common", "async-original-disabled", False, 4096, 180, server, client, 128)
            run_case(root, collector, common, "pool", "async-pooled-disabled", False, 4096, 180, server, client, 128)
            run_case(root, collector, inline, "inline", "async-inline-disabled", False, 4096, 120, server, client, 128)
            run_case(root, collector, common, "common", "async-original-enabled", True, 4096, 180, server, client, 128, False)
        else:
            cp = fixture(root / "sync-source", "sync")
            # An uninstrumented control checks observer effect and reproduces the original high-throughput load.
            run_case(root, collector, cp, "sync", "sync-4096-control", True, 4096, 180, server, client, 128, False)
            run_case(root, collector, cp, "sync", "sync-4096-observed", True, 4096, 300, server, client, 128)
            # Positive (small-batch) control and larger-batch alternative use the same SDK instrumentation.
            run_case(root, collector, cp, "sync", "sync-2048-observed", True, 2048, 120, server, client, 128)
            run_case(root, collector, cp, "sync", "sync-8192-observed", True, 8192, 180, server, client, 128)
    finally:
        collector.stop()
    emit(root, dict(type="completed", suite=args.suite))
if __name__ == "__main__":
    main()
