#!/usr/bin/env python3
"""Temporary benchmark. No modifications to Feat itself."""
import argparse
import json
import os
import pathlib
import random
import select
import subprocess
import threading
import time
import xml.etree.ElementTree as ET

import benchmark as b
import production as p

BATCHES = (2048, 4096, 8192)
PROTOCOLS = ("http/protobuf", "grpc")
QUEUE = 65536
SDK_POM = """<project xmlns="http://maven.apache.org/POM/4.0.0">
<modelVersion>4.0.0</modelVersion><groupId>bench</groupId><artifactId>sdk-capacity</artifactId><version>1</version>
<properties><maven.compiler.source>8</maven.compiler.source><maven.compiler.target>8</maven.compiler.target></properties>
<dependencies>
<dependency><groupId>io.opentelemetry</groupId><artifactId>opentelemetry-sdk</artifactId><version>{version}</version></dependency>
<dependency><groupId>io.opentelemetry</groupId><artifactId>opentelemetry-exporter-otlp</artifactId><version>{version}</version></dependency>
</dependencies>
<build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId><version>3.13.0</version></plugin></plugins></build>
</project>"""


class Collector(p.Collector):
    def __init__(self, out, cpus, exe):
        super().__init__(out, cpus, exe)
        grpc = b.port()
        while str(grpc) in self.endpoint + self.metrics:
            grpc = b.port()
        self.grpc_endpoint = f"http://127.0.0.1:{grpc}"
        s = self.config.read_text()
        self.config.write_text(s.replace("      http:\n", f"      grpc:\n        endpoint: 127.0.0.1:{grpc}\n      http:\n"))
        self.last = None

    def snapshot(self):
        self.last = super().snapshot()
        return self.last

    def endpoint_for(self, protocol):
        return self.grpc_endpoint if protocol == "grpc" else self.endpoint


def fixture_sdk(out, version):
    root = out / "sdk"
    src = root / "src/main/java/bench"
    src.mkdir(parents=True, exist_ok=True)
    (src / "SdkCapacity.java").write_text(pathlib.Path(__file__).with_name("SdkCapacity.java").read_text())
    (root / "pom.xml").write_text(SDK_POM.format(version=version))
    with (root / "build.log").open("w") as log:
        b.run(["mvn", "-B", "compile", "dependency:build-classpath",
               "-Dmdep.includeScope=runtime", "-Dmdep.outputFile=target/cp.txt"],
              cwd=root, stdout=log, stderr=subprocess.STDOUT)
    return str(root / "target/classes") + os.pathsep + (root / "target/cp.txt").read_text().strip()


def launch_feat(out, cp, label, protocol, batch, collector, cpus):
    port = b.port()
    gc = out / f"{label}.gc.log"
    log = (out / f"{label}.server.log").open("w")
    cmd = ["java", "-Xms256m", "-Xmx256m", f"-XX:ActiveProcessorCount={len(cpus)}",
           f"-Xlog:gc:file={gc}", "-Dfeat.profiles.active=prod",
           "-Dotel.service.name=cloud-export-capacity", "-Dotel.traces.exporter=otlp",
           "-Dotel.metrics.exporter=otlp", "-Dotel.exporter.otlp.protocol=" + protocol,
           "-Dotel.exporter.otlp.endpoint=" + collector.endpoint_for(protocol),
           "-Dotel.traces.sampler=parentbased_always_on", f"-Dotel.bsp.max.queue.size={QUEUE}",
           f"-Dotel.bsp.max.export.batch.size={batch}", "-Dotel.bsp.schedule.delay=200",
           "-Dotel.metric.export.interval=1000", "-Dotel.exporter.otlp.timeout=1000",
           "-cp", cp, "bench.App", str(port)]
    app = subprocess.Popen(p.pin(cpus, cmd), stdout=subprocess.DEVNULL, stderr=log,
                           env={k: v for k, v in os.environ.items() if not k.startswith("OTEL_")})
    url = f"http://127.0.0.1:{port}/probe"
    try:
        b.ready(url, app, b"ok")
    except Exception:
        b.stop(app)
        log.close()
        raise
    return app, url, gc, log


def feat_test(out, cp, protocol, batch, r, collector, server, client, seconds):
    label = f"feat-r{r}-{protocol.split('/')[0]}-b{batch}"
    app, url, gc, log = launch_feat(out, cp, label, protocol, batch, collector, server)
    try:
        p.warm(app, url, client, 256, 10)
        time.sleep(8)
        row = p.measure(out, app, url, gc, collector, client, label, "enabled-export", 256, seconds, "healthy")
        at2 = collector.last
        time.sleep(8)
        after10 = collector.snapshot()
        extra = p.delta(at2, after10)
        # Graceful shutdown flush included separately, not in application timing.
        b.stop(app)
        after_stop = collector.snapshot()
        after10spans = row["telemetry"]["spans"] + extra["spans"]
        final = after10spans + p.delta(after10, after_stop)["spans"]
        p.emit(out, dict(type="capacity", mode="feat", protocol=protocol, batch=batch, round=r,
                         requests=row["requests"], seconds=row["seconds"], rps=row["rps"],
                         p99_us=row["p99_us"], rss_mean_mib=row["rss_mean_mib"],
                         rss_peak_mib=row["rss_peak_mib"], cpu_ms_per_1000=row["app_cpu_ms_per_1000"],
                         errors=row["errors"], accepted_at_2s=row["telemetry"]["spans"], accepted_at_10s=after10spans,
                         accepted_after_shutdown=final, refused_spans=row["telemetry"]["refused_spans"]+extra["refused_spans"]+p.delta(after10,after_stop)["refused_spans"],
                         span_ratio=final/max(row["requests"],1)))
        return row["errors"] == 0 and final > 0
    finally:
        b.stop(app)
        log.close()
        time.sleep(1)


def sdk_test(out, cp, mode, protocol, batch, rate, r, collector, server, seconds):
    label = f"sdk-{mode}-r{r}-{protocol.split('/')[0]}-b{batch}-rate{rate}"
    log = out / (label + ".log")
    gc = out / (label + ".gc.log")
    with log.open("w") as err:
        proc = subprocess.Popen(p.pin(server, ["java", "-Xms256m", "-Xmx256m",
                  f"-XX:ActiveProcessorCount={len(server)}", f"-Xlog:gc:file={gc}",
                  "-cp", cp, "bench.SdkCapacity", mode, protocol, collector.endpoint_for(protocol),
                  str(batch), str(rate), str(seconds)]), stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                  stderr=err, text=True)
        try:
            if not select.select([proc.stdout], [], [], 90)[0] or proc.stdout.readline().strip() != "READY":
                raise RuntimeError(f"SDK not ready: {label}")
            before = collector.snapshot()
            rss = []
            done = threading.Event()
            cpu_before = b.proc_stats(proc.pid)[0]
            col_cpu_before = b.proc_stats(collector.proc.pid)[0]
            start = time.monotonic()
            def sample():
                while not done.is_set():
                    try:
                        cpu, mem = b.proc_stats(proc.pid)
                        rss.append(((time.monotonic()-start), cpu, mem/1024))
                    except (OSError, ValueError, TypeError):
                        break
                    done.wait(.25)
            t = threading.Thread(target=sample, daemon=True)
            t.start()
            try:
                output, _ = proc.communicate(input="go\n", timeout=seconds+120)
            finally:
                done.set()
                t.join()
            (out / (label + ".stdout.log")).write_text(output)
            if proc.returncode:
                raise RuntimeError(f"SDK exited {proc.returncode}: {label} {output}")
            raw = next(x for x in output.splitlines() if x.startswith("SDK_RESULT "))
            result = json.loads(raw[len("SDK_RESULT "):])
            time.sleep(1)
            accepted = p.delta(before, collector.snapshot())
            with (out / (label + ".resources.csv")).open("w") as f:
                f.write("elapsed_s,cpu_s,rss_mib\n")
                for x in rss:
                    f.write(",".join(map(str,x)) + "\n")
            result.update(type="capacity", mode=mode, protocol=protocol, batch=batch, round=r,
                          target_rate=rate, accepted_spans=accepted["spans"], refused_spans=accepted["refused_spans"],
                          generated_per_second=result["generated"]/result["seconds"],
                          accepted_per_second=accepted["spans"]/result["seconds"],
                          gap_before_export=result["generated"]-result["attempted"],
                          rss_peak_mib=max((x[2] for x in rss), default=0),
                          sampled_cpu_seconds=max((x[1] for x in rss), default=cpu_before)-cpu_before,
                          collector_cpu_seconds=b.proc_stats(collector.proc.pid)[0]-col_cpu_before)
            p.emit(out, result)
            return result["flush_success"] and result["generated"] > 0 and accepted["spans"] > 0
        finally:
            b.stop(proc)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--collector", required=True)
    parser.add_argument("--suite", choices=["feat", "sdk"], required=True)
    parser.add_argument("--seconds", type=int, default=20)
    parser.add_argument("--rounds", type=int, default=3)
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    (out/"results.jsonl").write_text("")
    (out/"percentiles.lua").write_text(b.LUA)
    server, client, col = p.cpu_layout()
    if not client:
        client = col = server
    ns = {"m":"http://maven.apache.org/POM/4.0.0"}
    version = ET.parse("feat-otlp-starter/pom.xml").findtext("m:properties/m:opentelemetry.version", namespaces=ns)
    assert version
    p.emit(out, dict(type="environment", suite=args.suite, sdk_version=version, heap_mib=256,
                     server_cpus=server, client_cpus=client, collector_cpus=col, queue=QUEUE,
                     batches=BATCHES, protocols=PROTOCOLS, source_commit=os.environ.get("TESTED_COMMIT"),
                     sdk_metrics="off for trace isolation; distinct resource and no HTTP business load",
                     direct_mode="serial exporter only, repeats prebuilt SpanData with identical IDs",
                     seconds=args.seconds))
    cp = b.fixture(out, True, "mvn", False) if args.suite=="feat" else fixture_sdk(out, version)
    collector = Collector(out, col, args.collector)
    ok = []
    try:
        collector.start()
        for r in range(1,args.rounds+1):
            cases = [(proto,batch) for proto in PROTOCOLS for batch in BATCHES]
            random.Random(r+256).shuffle(cases)
            for proto,batch in cases:
                if args.suite == "feat":
                    ok.append(feat_test(out,cp,proto,batch,r,collector,server,client,args.seconds))
                else:
                    for rate in (40000,80000):
                        ok.append(sdk_test(out,cp,"batch",proto,batch,rate,r,collector,server,args.seconds))
                    ok.append(sdk_test(out,cp,"direct",proto,batch,0,r,collector,server,args.seconds))
        p.emit(out, dict(type="checks", passed=all(ok), cases=len(ok), unsuccessful=sum(not x for x in ok)))
        if not all(ok):
            raise SystemExit(2)
    finally:
        collector.stop()


if __name__ == "__main__":
    main()
