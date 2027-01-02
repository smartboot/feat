#!/usr/bin/env python3
"""Same-runner comparison using the actual experimental Sender in feat-otlp-starter."""
import argparse
import os
import pathlib
import random
import signal
import subprocess
import time
import zipfile

import benchmark as b
import production_4096 as p

SENDERS = ("okhttp", "jdk", "feat")
VERSION = "1.49.0"
SPI = "META-INF/services/io.opentelemetry.exporter.internal.http.HttpSenderProvider"
PROVIDERS = {
    "okhttp": "io.opentelemetry.exporter.sender.okhttp.internal.OkHttpHttpSenderProvider",
    "jdk": "io.opentelemetry.exporter.sender.jdk.internal.JdkHttpSenderProvider",
    "feat": "tech.smartboot.feat.otlp.FeatHttpSenderProvider",
}
CASE = "enabled-export-4096"


def fixture(out, sender):
    directory = out / sender
    src = directory / "src/main/java/bench"
    resources = directory / "src/main/resources"
    src.mkdir(parents=True)
    resources.mkdir(parents=True)
    (src / "App.java").write_text(b.SOURCE)
    exclusion = "" if sender == "okhttp" else (
        "<exclusions><exclusion><groupId>io.opentelemetry</groupId>"
        "<artifactId>opentelemetry-exporter-sender-okhttp</artifactId></exclusion></exclusions>")
    dep = ("<dependency><groupId>tech.smartboot.feat</groupId>"
           "<artifactId>feat-otlp-starter</artifactId><version>${feat.version}</version>"
           + exclusion + "</dependency>")
    if sender != "okhttp":
        artifact = "opentelemetry-exporter-sender-jdk" if sender == "jdk" else "opentelemetry-exporter-common"
        dep += (f"<dependency><groupId>io.opentelemetry</groupId><artifactId>{artifact}</artifactId>"
                f"<version>{VERSION}</version></dependency>")
    if sender == "feat":
        (resources / SPI).parent.mkdir(parents=True)
        (resources / SPI).write_text(PROVIDERS[sender] + "\n")
    (directory / "pom.xml").write_text(b.POM.replace("{starter}", dep))
    for name in ("feat", "feat-dev", "feat-prod"):
        (resources / (name + ".yml")).write_text(
            f"feat:\n  observability:\n    otlp:\n      enabled: {str(name == 'feat-prod').lower()}\n      traces: true\n      metrics: true\n")
    with (directory / "build.log").open("w") as log:
        b.run(["mvn", "-B", "clean", "compile", "dependency:build-classpath",
               "-Dmdep.includeScope=runtime", "-Dmdep.outputFile=target/cp.txt",
               "dependency:tree", "-Dscope=runtime", "-DoutputFile=target/tree.txt"],
              cwd=directory, stdout=log, stderr=subprocess.STDOUT)
    jars = [pathlib.Path(x) for x in (directory / "target/cp.txt").read_text().strip().split(os.pathsep)]
    providers = []
    has_feat_sender = False
    for jar in jars:
        with zipfile.ZipFile(jar) as z:
            if "tech/smartboot/feat/otlp/FeatHttpSenderProvider.class" in z.namelist():
                has_feat_sender = True
            if SPI in z.namelist():
                providers.extend(x.strip() for x in z.read(SPI).decode().splitlines()
                                 if x.strip() and not x.strip().startswith("#"))
    if sender == "feat":
        if not has_feat_sender:
            raise RuntimeError("starter does not contain Feat Sender")
        providers.append((resources / SPI).read_text().strip())
    files = {jar.name: jar.stat().st_size for jar in jars}
    p.emit(out, dict(type="dependencies", sender=sender, jar_count=len(jars), jar_bytes=sum(files.values()),
                     jars=files, providers=providers))
    if providers != [PROVIDERS[sender]]:
        raise RuntimeError(f"{sender}: unexpected HTTP sender providers {providers}")
    if sender != "okhttp" and any(x.startswith(("okhttp-", "okio-", "opentelemetry-exporter-sender-okhttp")) for x in files):
        raise RuntimeError(f"{sender}: OkHttp dependencies remain")
    return str(directory / "target/classes") + os.pathsep + os.pathsep.join(map(str, jars))


def launch(out, cp, label, collector, cpus):
    port = b.port()
    url = f"http://127.0.0.1:{port}/probe"
    gc = out / f"{label}.gc.log"
    log = (out / f"{label}.server.log").open("w")
    env = {k: v for k, v in os.environ.items() if not k.startswith("OTEL_")}
    cmd = ["java", "-Xms256m", "-Xmx256m", f"-XX:ActiveProcessorCount={len(cpus)}",
           f"-Xlog:gc:file={gc}", "-Dfeat.profiles.active=prod", "-Dotel.service.name=sender-bench",
           "-Dotel.traces.exporter=otlp", "-Dotel.metrics.exporter=otlp", "-Dotel.exporter.otlp.protocol=http/protobuf",
           f"-Dotel.exporter.otlp.endpoint={collector.endpoint}", "-Dotel.traces.sampler=parentbased_always_on",
           "-Dotel.bsp.max.queue.size=65536", "-Dotel.bsp.max.export.batch.size=4096",
           "-Dotel.bsp.schedule.delay=200", "-Dotel.metric.export.interval=1000",
           "-Dotel.exporter.otlp.timeout=1000", "-Dotel.java.exporter.otlp.retry.disabled=true",
           "-cp", cp, "bench.App", str(port)]
    app = subprocess.Popen(p.pin(cpus, cmd), stdout=subprocess.DEVNULL, stderr=log, env=env)
    try:
        b.ready(url, app, b"ok")
    except Exception:
        b.stop(app)
        log.close()
        raise
    return app, url, gc, log


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", required=True, type=pathlib.Path)
    parser.add_argument("--collector", required=True)
    parser.add_argument("--suite", required=True, choices=("load", "fault"))
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    (out / "percentiles.lua").write_text(b.LUA)
    (out / "results.jsonl").write_text("")
    server, client, col = p.cpu_layout()
    if len(server) != 2 or not client or not col:
        raise RuntimeError("requires at least four CPUs for comparable affinity")
    p.emit(out, dict(type="environment", suite=args.suite, java=subprocess.run(["java", "-version"],
           capture_output=True, text=True).stderr, source_commit=os.environ.get("GITHUB_SHA"),
           server_cpus=server, client_cpus=client, collector_cpus=col,
           protocol="http/protobuf", compression="none", retry=False, batch_size=4096,
           queue=65536, exporter_timeout_ms=1000, feat_workers=2, heap_mib=256, async_handler=False,
           metric_interval_ms=1000, schedule_delay_ms=200, load_model="wrk closed-loop"))
    cps = {sender: fixture(out, sender) for sender in SENDERS}
    collector = p.Collector(out, col, args.collector)
    rows = []
    try:
        collector.start()
        rounds = 3 if args.suite == "load" else 1
        for round_id in range(1, rounds + 1):
            order = list(SENDERS)
            random.Random(round_id).shuffle(order)
            for sender in order:
                label = f"{sender}-r{round_id}"
                app, url, gc, log = launch(out, cps[sender], label, collector, server)
                try:
                    n = 256 if args.suite == "load" else 128
                    p.warm(app, url, client, n, 10)
                    phases = [("healthy", 20)] if args.suite == "load" else [
                        ("healthy", 60), ("collector_down", 60), ("collector_recovered", 60),
                        ("collector_stalled", 30), ("collector_recovered_after_stall", 60)]
                    for phase, seconds in phases:
                        if phase == "collector_down":
                            collector.stop(crash=True)
                        elif phase.startswith("collector_recovered"):
                            collector.start()
                        paused = None
                        if phase == "collector_stalled":
                            # Freeze the real Collector: existing TCP connections no longer get responses.
                            # Hide it from measure() so its frozen metrics endpoint is never queried.
                            paused = collector.proc
                            os.kill(paused.pid, signal.SIGSTOP)
                            collector.proc = None
                        try:
                            row = p.measure(out, app, url, gc, collector, client,
                                            label + "-" + phase, CASE, n, seconds, phase)
                            rows.append(row)
                        finally:
                            if paused is not None:
                                # Restart instead of resuming to avoid mixing old buffered data
                                # from the suspended Collector into recovered-phase counters.
                                collector.proc = paused
                                collector.stop(crash=True)
                    before = collector.snapshot()
                    b.stop(app)
                    after = collector.snapshot()
                    p.emit(out, dict(type="shutdown", sender=sender, label=label,
                                     returncode=app.returncode, telemetry=p.delta(before, after)))
                finally:
                    b.stop(app)
                    log.close()
                    lines = (out / f"{label}.server.log").read_text(errors="replace").splitlines()
                    p.emit(out, dict(type="sender_log_summary", sender=sender, label=label,
                        timeout_lines=sum("timed out" in x.lower() or "timeout" in x.lower() for x in lines),
                        error_lines=sum("failed" in x.lower() or "exception" in x.lower() for x in lines),
                        # SDK logging can be rate limited: these are log lines, not failure counters.
                        examples=[x[:500] for x in lines if "timed out" in x.lower()
                                  or "timeout" in x.lower() or "failed" in x.lower()][:12]))
                    if collector.proc is None:
                        collector.start()
                    time.sleep(2)
        errors = [r["label"] for r in rows if r["errors"]]
        missing = [r["label"] for r in rows if r["phase"] not in ("collector_down", "collector_stalled")
                   and (not r["telemetry"] or not r["telemetry"]["spans"] or not r["telemetry"]["metric_points"])]
        refused = [r["label"] for r in rows if r["telemetry"] and
                   (r["telemetry"]["refused_spans"] or r["telemetry"]["refused_metric_points"])]
        p.emit(out, dict(type="checks", errors=errors, missing=missing, refused=refused,
                         passed=not (errors or missing or refused)))
        if errors or missing or refused:
            raise SystemExit(2)
    finally:
        collector.stop()


if __name__ == "__main__":
    main()
