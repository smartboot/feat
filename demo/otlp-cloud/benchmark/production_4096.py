#!/usr/bin/env python3
"""Temporary OTLP load/soak/fault validation. Uses the repository benchmark fixtures."""
import argparse
import csv
import json
import os
import pathlib
import random
import re
import subprocess
import threading
import time

import benchmark as b

CASES = ("no-starter", "disabled", "enabled-export-2048", "enabled-export-4096")


def emit(out, record):
    print("VALIDATION " + json.dumps(record, sort_keys=True), flush=True)
    with (out / "results.jsonl").open("a") as f:
        f.write(json.dumps(record, sort_keys=True) + "\n")


def counters(url):
    values = {"spans": 0.0, "metric_points": 0.0, "refused_spans": 0.0, "refused_metric_points": 0.0}
    names = {"otelcol_receiver_accepted_spans": "spans",
             "otelcol_receiver_accepted_metric_points": "metric_points",
             "otelcol_receiver_refused_spans": "refused_spans",
             "otelcol_receiver_refused_metric_points": "refused_metric_points"}
    for line in b.get(url).decode().splitlines():
        m = re.match(r"^(\w+)(?:\{.*\})?\s+([-+\d.eE]+)(?:\s|$)", line)
        if m:
            key = names.get(m[1].removesuffix("_total"))
            if key:
                values[key] += float(m[2])
    return values


def delta(before, after):
    return {key: round(after[key] - before[key]) for key in before}


def cpu_layout():
    cpus = sorted(os.sched_getaffinity(0))
    if len(cpus) >= 4:
        return cpus[:2], cpus[2:-1], cpus[-1:]
    return cpus[:1], cpus[1:], cpus[1:]


def pin(cpus, cmd):
    return b.pinned(",".join(map(str, cpus)), cmd)


class Collector:
    def __init__(self, out, cpus, executable):
        self.out, self.cpus, self.executable = out, cpus, executable
        port, metrics = b.port(), b.port()
        while metrics == port:
            metrics = b.port()
        self.endpoint = f"http://127.0.0.1:{port}"
        self.metrics = f"http://127.0.0.1:{metrics}/metrics"
        self.config = out / "collector.yml"
        self.config.write_text(b.CONFIG.format(port=port, metrics=metrics))
        self.proc = None
        self.log = None
        self.starts = 0

    def start(self):
        self.starts += 1
        self.log = (self.out / f"collector-{self.starts}.log").open("w")
        self.proc = subprocess.Popen(pin(self.cpus, [self.executable, "--config", str(self.config)]),
                                     stdout=self.log, stderr=subprocess.STDOUT)
        b.ready(self.metrics, self.proc)

    def stop(self, crash=False):
        if self.proc is not None:
            if crash and self.proc.poll() is None:
                self.proc.kill()
                self.proc.wait(timeout=10)
            else:
                b.stop(self.proc)
            self.proc = None
        if self.log:
            self.log.close()
            self.log = None

    def snapshot(self):
        if self.proc is None:
            return None
        return counters(self.metrics)


def launch(args, out, cp, case, label, collector, cpus):
    p = b.port()
    profile = "prod" if case.startswith("enabled") else "dev"
    exporter = "otlp" if case.startswith("enabled") else "none"
    sampler = "parentbased_traceidratio" if case.endswith("10pct") else "parentbased_always_on"
    env = {k: v for k, v in os.environ.items() if not k.startswith("OTEL_")}
    gc = out / f"{label}.gc.log"
    log = (out / f"{label}.server.log").open("w")
    cmd = ["java", "-Xms256m", "-Xmx256m", f"-XX:ActiveProcessorCount={len(cpus)}",
           f"-Xlog:gc:file={gc}", f"-Dfeat.profiles.active={profile}",
           "-Dotel.service.name=cloud-production-validation",
           f"-Dotel.traces.exporter={exporter}", f"-Dotel.metrics.exporter={exporter}",
           "-Dotel.exporter.otlp.protocol=http/protobuf",
           f"-Dotel.exporter.otlp.endpoint={collector.endpoint}",
           f"-Dotel.traces.sampler={sampler}", "-Dotel.traces.sampler.arg=0.1",
           "-Dotel.bsp.max.queue.size=65536", f"-Dotel.bsp.max.export.batch.size={2048 if case.endswith('2048') else 4096}",
           "-Dotel.bsp.schedule.delay=200", "-Dotel.metric.export.interval=1000",
           "-Dotel.exporter.otlp.timeout=1000", "-cp", cp, "bench.App", str(p)]
    app = subprocess.Popen(pin(cpus, cmd), stdout=subprocess.DEVNULL, stderr=log, env=env)
    url = f"http://127.0.0.1:{p}/probe"
    try:
        b.ready(url, app, b'"data":"ok"' if args.asynchronous else b"ok")
    except Exception:
        b.stop(app)
        log.close()
        raise
    return app, url, gc, log


def gc_stats(path):
    if not path.exists():
        return (0, 0.0)
    lines = [x for x in path.read_text().splitlines() if "Pause" in x]
    ms = sum(float(m[1]) for x in lines if (m := re.search(r"([\d.]+)ms\s*$", x)))
    return len(lines), ms


def measure(out, app, url, gc, collector, client_cpus, label, case, concurrency, seconds, phase):
    samples = []
    done = threading.Event()
    start = time.monotonic()
    proc_before = b.proc_stats(app.pid)
    cp_before = b.proc_stats(collector.proc.pid) if collector.proc else None
    metric_before = collector.snapshot()
    gc_before = gc_stats(gc)
    def sample():
        while not done.is_set():
            try:
                cpu, rss = b.proc_stats(app.pid)
                col = b.proc_stats(collector.proc.pid) if collector.proc else None
                samples.append({"elapsed_s": round(time.monotonic()-start, 3), "cpu_s": cpu,
                                "rss_mib": rss / 1024, "collector_cpu_s": col[0] if col else None,
                                "collector_rss_mib": col[1]/1024 if col else None})
            except (OSError, ValueError, AttributeError):
                break
            done.wait(1)
    thread = threading.Thread(target=sample, daemon=True)
    thread.start()
    try:
        cmd = pin(client_cpus, ["wrk", "-t", str(max(1, len(client_cpus))), "-c", str(concurrency),
                               "--latency", "--timeout", "5s", "-d", f"{seconds}s",
                               "-s", str(out / "percentiles.lua"), url])
        result = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=seconds+35)
        (out / f"{label}.wrk.log").write_text(result.stdout)
        if result.returncode:
            raise RuntimeError(f"wrk exited {result.returncode} for {label}: {result.stdout[-1500:]}")
    finally:
        done.set()
        thread.join()
    after = b.proc_stats(app.pid)
    col_after = b.proc_stats(collector.proc.pid) if collector.proc else None
    gc_after = gc_stats(gc)
    # allow the short exporter interval to deliver data after load ends
    if collector.proc:
        time.sleep(2)
    metric_2s = collector.snapshot()
    if collector.proc:
        time.sleep(8)
    metric_after = collector.snapshot()
    measured = next((x for x in result.stdout.splitlines() if x.startswith("RESULT,")), None)
    if not measured:
        raise RuntimeError(f"wrk did not emit statistics: {label}")
    _, requests, micros, connect, read, write, timeout, status, p50, p95, p99 = measured.split(",")
    n, duration = int(requests), int(micros)/1_000_000
    error = dict(zip(("connect", "read", "write", "timeout", "status"),
                     map(int, (connect, read, write, timeout, status))))
    telemetry = delta(metric_before, metric_after) if metric_before is not None else None
    rss = [x["rss_mib"] for x in samples] + [after[1]/1024]
    col_rss = [x["collector_rss_mib"] for x in samples if x["collector_rss_mib"] is not None]
    if col_after:
        col_rss.append(col_after[1]/1024)
    row = dict(type="measurement", label=label, case=case, phase=phase, concurrency=concurrency,
               seconds=round(duration, 3), requests=n, rps=round(n/duration, 2),
               successful_rps=round((n-error["status"])/duration, 2),
               p50_us=float(p50), p95_us=float(p95), p99_us=float(p99),
               errors=sum(error.values()), error_detail=error,
               app_cpu_seconds=round(after[0]-proc_before[0], 3),
               app_cpu_ms_per_1000=round((after[0]-proc_before[0])*1e6/max(n,1), 2),
               rss_start_mib=round(proc_before[1]/1024, 2), rss_end_mib=round(after[1]/1024, 2),
               rss_peak_mib=round(max(rss), 2), rss_mean_mib=round(sum(rss)/len(rss), 2),
               gc_pauses=gc_after[0]-gc_before[0], gc_pause_ms=round(gc_after[1]-gc_before[1], 3),
               collector_cpu_seconds=round(col_after[0]-cp_before[0],3) if col_after and cp_before else None,
               collector_rss_peak_mib=round(max(col_rss),2) if col_rss else None,
               telemetry=telemetry,
               telemetry_at_2s=delta(metric_before, metric_2s) if metric_before is not None else None,
               protocol="http/protobuf", batch_size=2048 if case.endswith("2048") else 4096)
    if telemetry and n:
        row["span_ratio"] = round(telemetry["spans"]/n, 6)
    with (out / f"{label}.resources.csv").open("w") as f:
        if samples:
            writer = csv.DictWriter(f, fieldnames=list(samples[0]))
            writer.writeheader()
            writer.writerows(samples)
    emit(out, row)
    return row


def warm(app, url, client, concurrency, seconds):
    subprocess.run(pin(client, ["wrk", "-t", str(max(1, len(client))), "-c", str(concurrency),
                                "-d", f"{seconds}s", "--timeout", "5s", url]),
                   stdout=subprocess.DEVNULL, check=True, timeout=seconds+30)
    if app.poll() is not None:
        raise RuntimeError("application exited during warmup")
    time.sleep(10)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--collector", required=True)
    parser.add_argument("--suite", choices=["load", "soak", "fault"], required=True)
    parser.add_argument("--async", dest="asynchronous", action="store_true")
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--seconds", type=int, default=20)
    parser.add_argument("--soak-seconds", type=int, default=1800)
    parser.add_argument("--fault-seconds", type=int, default=120)
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    (out/"percentiles.lua").write_text(b.LUA)
    (out/"results.jsonl").write_text("")
    server_cpus, client_cpus, collector_cpus = cpu_layout()
    if not client_cpus:
        client_cpus = server_cpus
        collector_cpus = server_cpus
    java = subprocess.run(["java", "-version"], capture_output=True, text=True).stderr
    emit(out, dict(type="environment", suite=args.suite, asynchronous=args.asynchronous, java=java,
                   server_cpus=server_cpus, client_cpus=client_cpus, collector_cpus=collector_cpus,
                   affinity_shared=bool(set(client_cpus)&set(collector_cpus)),
                   heap_mib=256, feat_workers=2, trace_queue=65536, trace_batch="2048 (load control) / 4096 (primary)",
                   protocol="http/protobuf", drain_seconds=10,
                   trace_export_delay_ms=200, metric_export_interval_ms=1000,
                   exporter_timeout_ms=1000, load_model="wrk closed-loop (not fixed rate)",
                   source_commit=os.environ.get("TESTED_COMMIT", "local")))
    starter = b.fixture(out, True, "mvn", args.asynchronous)
    baseline = b.fixture(out, False, "mvn", args.asynchronous) if args.suite == "load" else None
    collector = Collector(out, collector_cpus, args.collector)
    rows = []
    try:
        collector.start()
        if args.suite == "load":
            for n in (64, 256):
                for round_id in range(1, args.rounds+1):
                    cases = list(CASES)
                    random.Random(round_id+n).shuffle(cases)
                    for case in cases:
                        label = f"c{n}-r{round_id}-{case}"
                        cp = baseline if case == "no-starter" else starter
                        app, url, gc, log = launch(args, out, cp, case, label, collector, server_cpus)
                        try:
                            warm(app, url, client_cpus, n, 10)
                            rows.append(measure(out, app, url, gc, collector, client_cpus, label, case, n, args.seconds, "healthy"))
                        finally:
                            b.stop(app)
                            log.close()
                            time.sleep(1)
        elif args.suite == "soak":
            for case in ("disabled", "enabled-export-4096"):
                app, url, gc, log = launch(args, out, starter, case, case, collector, server_cpus)
                try:
                    warm(app, url, client_cpus, 128, 30)
                    rows.append(measure(out, app, url, gc, collector, client_cpus, case, case, 128, args.soak_seconds, "soak"))
                finally:
                    b.stop(app)
                    log.close()
                    time.sleep(2)
        else:
            for case in ("disabled", "enabled-export-4096"):
                app, url, gc, log = launch(args, out, starter, case, case, collector, server_cpus)
                try:
                    warm(app, url, client_cpus, 128, 20)
                    rows.append(measure(out, app, url, gc, collector, client_cpus, case+"-healthy", case, 128, 60, "healthy"))
                    collector.stop(crash=True)
                    rows.append(measure(out, app, url, gc, collector, client_cpus, case+"-down", case, 128, args.fault_seconds, "collector_down"))
                    collector.start()
                    rows.append(measure(out, app, url, gc, collector, client_cpus, case+"-recovered", case, 128, args.fault_seconds, "collector_recovered"))
                    if app.poll() is not None:
                        raise RuntimeError("application did not survive collector restart")
                finally:
                    b.stop(app)
                    log.close()
                    if collector.proc is None:
                        collector.start()
                    time.sleep(2)
        # Reconstruct a compact result table without hiding failed measurements.
        bad = [x["label"] for x in rows if x["errors"]]
        missing = [x["label"] for x in rows if x["case"].startswith("enabled") and x["phase"] != "collector_down"
                   and (not x["telemetry"] or x["telemetry"]["spans"] <= 0 or x["telemetry"]["metric_points"] <= 0)]
        unexpected = [x["label"] for x in rows if not x["case"].startswith("enabled") and x["telemetry"]
                      and (x["telemetry"]["spans"] > 0 or x["telemetry"]["metric_points"] > 0)]
        # Diagnostic acceptance target, not a contractual SLA. Only compare healthy
        # full-sampling phases for the primary 4096 config. Recovered phases can
        # contain backlog, while 2048 is intentionally a comparison group.
        gaps = [x["label"] for x in rows if x["case"] == "enabled-export-4096"
                and x["phase"] in ("healthy", "soak") and x.get("span_ratio", 0) < .99]
        refused = [x["label"] for x in rows if x["telemetry"] and
                   (x["telemetry"]["refused_spans"] > 0 or x["telemetry"]["refused_metric_points"] > 0)]
        emit(out, dict(type="checks", errors=bad, no_telemetry=missing, unexpected_disabled_telemetry=unexpected,
                       primary_healthy_below_99pct=gaps, collector_refused=refused,
                       passed=not (bad or missing or unexpected or gaps or refused)))
        if bad or missing or unexpected or gaps or refused:
            raise SystemExit(2)
    finally:
        collector.stop()


if __name__ == "__main__":
    main()
