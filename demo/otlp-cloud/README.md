# Feat Cloud OTLP example (development branch)

Build with the same checkout rather than the released 2.5.0 artifacts:

```sh
mvn -pl feat-cloud-starter,feat-otlp-starter -am install -DskipTests
mvn -f demo/otlp-cloud/pom.xml clean test
```

The integration test starts actual Feat Cloud HTTP servers and a loopback OTLP HTTP
receiver that decodes the official protobuf messages. It verifies the dev (disabled),
prod, metrics-only and traces-only profiles, remote parent IDs, route templates,
sync and delayed async success/failure, 404 and 500 semantics, and histogram counts.

To connect to a real Collector, set `OTEL_SERVICE_NAME=orders`,
`OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4318`, select `prod` with
`-Dfeat.profiles.active=prod` and run `example.otlp.Bootstrap` with the Maven runtime
classpath (e.g. from an IDE). GET `/orders/123` or `/orders/async/123`.
The default protocol is `http/protobuf`; SDK options and credentials use
standard OpenTelemetry configuration.

Scope: finite HTTP/1.x Cloud `@RequestMapping` methods, including AsyncResponse.
No HTTP client, MCP, RouterHandler factory, HTTP/2, SSE or WebSocket instrumentation.
The duration measures the route handler (including async response serialization),
not network flush or header/body parsing; early routing/authentication rejections
are excluded. Arbitrary user executor tasks require explicit context capture and
wrapping. Shutdown uses the existing Cloud lifecycle, not graceful request drain.
