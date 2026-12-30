# Feat Cloud OTLP example (development branch)

Build with the same checkout rather than the released 2.5.0 artifacts:

```sh
mvn -pl feat-cloud-starter,feat-otlp-starter -am install -DskipTests
mvn -f demo/otlp-cloud/pom.xml clean test
```

The integration test starts actual Feat Cloud HTTP servers and a loopback OTLP HTTP
receiver that decodes the official protobuf messages. It verifies the dev (disabled),
prod, metrics-only, traces-only and gzip profiles, remote parent IDs, route templates,
sync and delayed async success/failure, 404 and 500 semantics, and histogram counts.
It also sends 30 concurrent requests with distinct trace/parent IDs through one
reused completion worker, checks that an uninstrumented route on a reused
connection (including after async completion) sees no preceding span, checks that
completion and JSON serialization do not replace the completing worker's ambient
context, exercises already-completed, cancelled and failed serialization, and
verifies exactly-once observation of disconnected/unfinished requests on shutdown.
Generated sources for every profile must reuse the original `AsyncResponse` via
`response` or `gzipResponse`, without creating any additional response or Future.
It checks `http.server.active_requests` as a non-monotonic UpDownCounter (unit
`{request}`), including active counts remaining unchanged on disconnect and
decreasing only on completion or shutdown, verifies
HTTP protocol version and excludes raw path/query from metric attributes.
A rejecting OTLP receiver returns HTTP 503 to the official exporters and then
recovers; tests assert intact application responses, configured exporter headers,
continued export and independent metrics for an unsampled remote parent.
A separate test delays the response to a periodic metric export until shutdown
has recorded pending requests; the final histogram must still contain both requests.
Dynamic profiles verify that runtime signal flags can enable or disable tracing
and metrics without recompilation. Direct lifecycle tests cover startup failure,
idempotent shutdown and the SDK-free, wrapper-free path when both signals are off.

Run `bash demo/otlp-cloud/check-bean.sh` to verify a real injected business Bean
can use the SDK during initialization and destruction, including failed startup.
Compile-time disabled profiles intentionally do not register the Bean.

To connect to a real Collector, set `OTEL_SERVICE_NAME=orders`,
`OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4318`, select `prod` with
`-Dfeat.profiles.active=prod` and run `example.otlp.Bootstrap` with the Maven runtime
classpath (e.g. from an IDE). GET `/orders/123` or `/orders/async/123`.
The default protocol is `http/protobuf`; SDK options and credentials use
standard OpenTelemetry configuration.

Scope: finite HTTP/1.x Cloud `@RequestMapping` methods, including AsyncResponse, and application-level header callback rejections.
No HTTP client, MCP, RouterHandler factory, HTTP/2, SSE or WebSocket instrumentation.
The duration measures the matched HTTP handler, including body-phase Router
interceptors and async response serialization, not network flush, wire-level header parsing or asynchronous body
reception. The generated
header callback installs an HttpHandler proxy on eligible routes, without
wrapping the Controller's RouterHandler or modifying Core. Arbitrary user
executor tasks require explicit context capture and wrapping. The original
AsyncResponse and its business Future are reused. A single proxy completion
ensures observation precedes Core's endpoint reset even when a synchronous
Controller's interceptor completes asynchronously. The observation is local to
the handler invocation and its completion callback. The SDK keeps only a set
of unfinished observations for shutdown. Closing a TCP connection or response
does not end a handler observation. Business futures that never complete retain
their observations until SDK shutdown; applications must ensure eventual
completion, timeout or cancellation. No request Context
is automatically installed during cross-thread response serialization; inline
serialization naturally runs in the Controller's scope. Rebuild applications
compiled with earlier development-branch OTLP wiring using `mvn clean compile`.
A single application plugin also observes responses committed or closed in
the header callback (including auth rejections), and exceptions from that
callback. It records the callback duration retrospectively, without allocating
a Future or installing Context in the callback. Normal requests retain their
handler-only timing. When a route template is unavailable, no `http.route`
attribute is recorded. This application-level rejection coverage can include
disabled modules' routes when another module has OTLP enabled. Header errors
with no committed response have no fabricated HTTP status. Fully disabled
applications do not install the plugin.

Shutdown uses the existing Cloud lifecycle, not graceful request drain.

## Reproducible performance comparison

After installing the framework above, run on Linux with JDK 21, Python 3, wrk
and the official OpenTelemetry Collector (tested with 0.123.0):

```sh
python3 demo/otlp-cloud/benchmark/benchmark.py --out /tmp/cloud-otlp-bench \
  --wrk /path/to/wrk --collector /path/to/otelcol --rounds 3
```

The script builds two applications with the same constant-response controller
(no OpenTelemetry application code); the baseline does not depend on the Starter,
while the second has dev/prod profiles. It rotates five cases: no Starter,
Starter disabled, enabled without exporters, enabled and exporting at 100%
sampling, and enabled and exporting with 10% trace sampling. The Collector
decodes real OTLP HTTP traffic and uses its nop exporter to avoid measuring a
particular backend. All cases use the same HTTP concurrency, warm-up, JVM heap,
and Feat worker count. Add `--async` to benchmark an actual cross-thread
AsyncResponse instead, and use `--cases` to select a subset of cases.
Optional `--server-cpus`, `--client-cpus` and
`--collector-cpus` pin processes to separate Linux CPU sets.

Each round records throughput, p50/p95/p99 latency, process CPU per 1,000
requests, RSS, GC pauses, HTTP errors and the Collector's accepted-span counter.
Check accepted spans against the expected sample volume: at saturation the
bounded SDK batch queue can drop spans rather than blocking requests. Results
are local microbenchmarks, not a production service-level guarantee.
