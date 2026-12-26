#!/usr/bin/env python3
"""Compare identical Cloud handlers with/without compile-time OTLP wiring.
Requires JDK 21, Maven, wrk, OpenTelemetry Collector, Linux /proc.
Run after installing the framework from this checkout; no external backend.
"""
import argparse
import csv
import os
import pathlib
import random
import re
import signal
import socket
import statistics
import subprocess
import time
import urllib.request

SOURCE = '''package bench;
import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.RequestMethod;
@Controller
public class App {
    @RequestMapping(value="/probe", method=RequestMethod.GET)
    public String probe() { return "ok"; }
    public static void main(String[] args) {
        FeatCloud.cloudServer(opts -> opts.threadNum(2)).listen(Integer.parseInt(args[0]));
    }
}
'''
ASYNC_SOURCE = SOURCE.replace("import tech.smartboot.feat.cloud.FeatCloud;",
    "import tech.smartboot.feat.cloud.FeatCloud;\nimport tech.smartboot.feat.cloud.AsyncResponse;\n"
    "import tech.smartboot.feat.cloud.RestResult;\nimport java.util.concurrent.CompletableFuture;").replace(
    'public String probe() { return "ok"; }',
    'public AsyncResponse probe() { AsyncResponse r = new AsyncResponse(); '
    'CompletableFuture.runAsync(() -> r.complete(RestResult.ok("ok"))); return r; }')
POM = '''<project xmlns="http://maven.apache.org/POM/4.0.0">
<modelVersion>4.0.0</modelVersion><groupId>bench</groupId><artifactId>cloud-otlp-bench</artifactId><version>1</version>
<properties><maven.compiler.source>8</maven.compiler.source><maven.compiler.target>8</maven.compiler.target><feat.version>2.5.0</feat.version></properties>
<dependencies>
<dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-cloud</artifactId><version>${feat.version}</version></dependency>
<dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-cloud-starter</artifactId><version>${feat.version}</version><scope>provided</scope></dependency>
{starter}
</dependencies>
<build><plugins><plugin><artifactId>maven-compiler-plugin</artifactId><version>3.13.0</version></plugin></plugins></build>
</project>'''
LUA = '''done = function(s, latency, requests)
  io.write(string.format("RESULT,%d,%d,%d,%d,%d,%d,%d,%.3f,%.3f,%.3f\\n",
    s.requests,s.duration,s.errors.connect,s.errors.read,s.errors.write,s.errors.timeout,s.errors.status,
    latency:percentile(50),latency:percentile(95),latency:percentile(99)))
end
'''
CONFIG = '''receivers:
  otlp:
    protocols:
      http:
        endpoint: 127.0.0.1:{port}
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
'''
CASES = ("no-starter", "disabled", "enabled-no-export", "enabled-export", "enabled-export-10pct")


def port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def run(cmd, **kw):
    return subprocess.run(cmd, check=True, **kw)


def get(url):
    # Never send local benchmark traffic via a proxy.
    return urllib.request.build_opener(urllib.request.ProxyHandler({})).open(url, timeout=2).read()


def ready(url, proc, expected=None):
    for _ in range(100):
        if proc.poll() is not None:
            raise RuntimeError(f"process exited: {proc.returncode}")
        try:
            if expected is None or expected in get(url):
                # For Collector also require the endpoint to answer.
                get(url)
                return
        except OSError:
            time.sleep(.1)
    raise RuntimeError(f"not ready: {url}")


def stop(proc):
    if proc.poll() is None:
        proc.send_signal(signal.SIGTERM)
        try:
            proc.wait(timeout=20)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


def fixture(out, starter, mvn, asynchronous):
    directory = out / ("starter" if starter else "baseline")
    src = directory / "src/main/java/bench"
    resources = directory / "src/main/resources"
    src.mkdir(parents=True, exist_ok=True)
    resources.mkdir(parents=True, exist_ok=True)
    (src / "App.java").write_text(ASYNC_SOURCE if asynchronous else SOURCE)
    dep = '<dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-otlp-starter</artifactId><version>${feat.version}</version></dependency>' if starter else ""
    (directory / "pom.xml").write_text(POM.replace("{starter}", dep))
    for name in ("feat", "feat-dev", "feat-prod"):
        enabled = str(starter and name == "feat-prod").lower()
        (resources / (name + ".yml")).write_text(f"feat:\n  observability:\n    otlp:\n      enabled: {enabled}\n      traces: true\n      metrics: true\n")
    with (directory / "build.log").open("w") as log:
        run([mvn, "-B", "clean", "compile", "dependency:build-classpath",
             "-Dmdep.includeScope=runtime", "-Dmdep.outputFile=target/cp.txt"], cwd=directory, stdout=log, stderr=subprocess.STDOUT)
    return str(directory / "target/classes") + os.pathsep + (directory / "target/cp.txt").read_text().strip()


def proc_stats(pid):
    stat = pathlib.Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
    cpu = (int(stat[11]) + int(stat[12])) / os.sysconf("SC_CLK_TCK")
    rss = int(re.search(r"^VmRSS:\s+(\d+)", pathlib.Path(f"/proc/{pid}/status").read_text(), re.M)[1])
    return cpu, rss


def accepted_spans(url):
    lines = get(url).decode().splitlines()
    return sum(float(line.rsplit(" ", 1)[1]) for line in lines
               if re.match(r"^otelcol_receiver_accepted_spans(?:_total)?(?:\{| )", line))


def pinned(cpus, cmd):
    return ["taskset", "-c", cpus] + cmd if cpus else cmd


def benchmark(args, out, collector_url, metrics_url, cp, case, round_id):
    name = f"{round_id}-{case}"
    profile = "prod" if case.startswith("enabled") else "dev"
    exporter = "otlp" if case.startswith("enabled-export") else "none"
    sampler = "parentbased_traceidratio" if case.endswith("10pct") else "parentbased_always_on"
    p = port()
    url = f"http://127.0.0.1:{p}/probe"
    gc = out / f"{name}.gc.log"
    env = {k: v for k, v in os.environ.items() if not k.startswith("OTEL_")}
    cmd = [args.java, "-Xms256m", "-Xmx256m", "-XX:ActiveProcessorCount=4",
           f"-Xlog:gc:file={gc}", f"-Dfeat.profiles.active={profile}", "-Dotel.service.name=cloud-benchmark",
           f"-Dotel.traces.exporter={exporter}", f"-Dotel.metrics.exporter={exporter}",
           "-Dotel.exporter.otlp.protocol=http/protobuf", f"-Dotel.exporter.otlp.endpoint={collector_url}",
           f"-Dotel.traces.sampler={sampler}", "-Dotel.traces.sampler.arg=0.1", "-Dotel.bsp.max.queue.size=65536",
           "-Dotel.bsp.max.export.batch.size=2048", "-Dotel.bsp.schedule.delay=200",
           "-Dotel.metric.export.interval=1000", "-cp", cp, "bench.App", str(p)]
    base = pinned(args.client_cpus, [args.wrk, "-t", str(args.threads), "-c", str(args.connections), "--latency"])
    with (out / f"{name}.server.log").open("w") as log:
        # Keep application stdout/stderr handling identical between cases; do not
        # alter framework/license behavior. Stdout is discarded during load.
        app = subprocess.Popen(pinned(args.server_cpus, cmd), stdout=subprocess.DEVNULL, stderr=log, env=env)
        try:
            ready(url, app, b'"data":"ok"' if args.asynchronous else b"ok")
            run(base + ["-d", f"{args.warmup}s", url], stdout=subprocess.DEVNULL)
            time.sleep(1.5)  # allow the warm-up exporter queue to drain
            exported_before = accepted_spans(metrics_url)
            cpu_before, _ = proc_stats(app.pid)
            gc_before = gc.read_text().count("Pause")
            measured = run(base + ["-d", f"{args.seconds}s", "-s", str(out / "percentiles.lua"), url],
                           stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            (out / f"{name}.wrk.log").write_text(measured.stdout)
            cpu_after, rss = proc_stats(app.pid)
            gc_after = gc.read_text().count("Pause")
            line = next(line for line in measured.stdout.splitlines() if line.startswith("RESULT,"))
            _, requests, micros, connect, read, write, timeout, status, p50, p95, p99 = line.split(",")
            n, ms = int(requests), int(micros) / 1_000_000
            errors = sum(map(int, (connect, read, write, timeout, status)))
            if errors:
                raise RuntimeError(f"{name} had {errors} errors; see {name}.wrk.log")
            # Drain after measurement (not part of measured CPU/RSS).
            time.sleep(2)
            exported = accepted_spans(metrics_url) - exported_before
            row = dict(round=round_id, case=case, requests=n, seconds=round(ms, 3), rps=round(n/ms, 1),
                       p50_us=round(float(p50), 1), p95_us=round(float(p95), 1), p99_us=round(float(p99), 1),
                       cpu_seconds=round(cpu_after-cpu_before, 3), cpu_ms_per_1000=round((cpu_after-cpu_before)*1e6/n, 2),
                       rss_mib=round(rss/1024, 1), gc_pauses=gc_after-gc_before, errors=errors,
                       collector_accepted_spans=int(exported))
            print(row, flush=True)
            return row
        finally:
            stop(app)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", required=True, type=pathlib.Path)
    parser.add_argument("--mvn", default="mvn")
    parser.add_argument("--java", default="java")
    parser.add_argument("--wrk", default="wrk")
    parser.add_argument("--collector", default="otelcol")
    parser.add_argument("--rounds", default=3, type=int)
    parser.add_argument("--async", dest="asynchronous", action="store_true",
                        help="use an AsyncResponse completed on a different worker")
    parser.add_argument("--cases", nargs="+", choices=CASES, default=list(CASES))
    parser.add_argument("--seconds", default=8, type=int)
    parser.add_argument("--warmup", default=5, type=int)
    parser.add_argument("--connections", default=32, type=int)
    parser.add_argument("--threads", default=2, type=int)
    parser.add_argument("--server-cpus", default="")
    parser.add_argument("--client-cpus", default="")
    parser.add_argument("--collector-cpus", default="")
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    (out / "percentiles.lua").write_text(LUA)
    baseline = fixture(out, False, args.mvn, args.asynchronous)
    starter = fixture(out, True, args.mvn, args.asynchronous)
    otlp, metrics = port(), port()
    config = out / "collector.yml"
    config.write_text(CONFIG.format(port=otlp, metrics=metrics))
    collector_url, metrics_url = f"http://127.0.0.1:{otlp}", f"http://127.0.0.1:{metrics}/metrics"
    rows = []
    with (out / "collector.log").open("w") as log:
        collector = subprocess.Popen(pinned(args.collector_cpus, [args.collector, "--config", str(config)]), stdout=log, stderr=log)
        try:
            ready(metrics_url, collector)
            for round_id in range(1, args.rounds + 1):
                cases = list(args.cases)
                random.Random(round_id).shuffle(cases)
                for case in cases:
                    row = benchmark(args, out, collector_url, metrics_url, baseline if case == "no-starter" else starter, case, round_id)
                    rows.append(row)
                    with (out / "results.csv").open("w") as csvfile:
                        writer = csv.DictWriter(csvfile, fieldnames=list(row))
                        writer.writeheader()
                        writer.writerows(rows)
        finally:
            stop(collector)
    print("Medians across rounds:")
    for case in args.cases:
        selected = [row for row in rows if row["case"] == case]
        print(case, {key: round(statistics.median(row[key] for row in selected), 2)
                     for key in ("rps", "p50_us", "p95_us", "p99_us", "cpu_ms_per_1000", "rss_mib", "gc_pauses")})


if __name__ == "__main__":
    main()
