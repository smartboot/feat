# Feat

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-hero.svg" alt="Feat — Build lean. Run fast. Think ahead." width="100%"/>
</p>

<p align="center">
  <strong>A lightweight Java foundation for HTTP services and AI-native applications.</strong><br/>
  From network I/O to models, agents and compile-time application wiring.
</p>

<p align="center">
  <a href="#quick-start">Try it in 30 seconds ↓</a> ·
  <a href="https://smartboot.tech/feat/en/guides/">Documentation</a> ·
  <a href="https://github.com/smartboot/feat/tree/master/demo">Runnable demos</a> ·
  <a href="README_zh.md">简体中文</a>
</p>

## One stack, three layers

Feat keeps the runtime lean, moves application wiring to compile time, and makes AI a first-class part of the Java stack.

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-architecture-en.svg" alt="Feat architecture: Core, AI and Cloud" width="100%"/>
</p>

**Core → AI → Cloud** is the dependency direction. Use each layer independently or combine them as your application grows.

- **Core** — A lightweight HTTP and networking foundation built on smart-socket AIO. Supports HTTP/1.0, HTTP/1.1, HTTP/2, WebSocket and SSE.
- **AI** — Model integration, tool calling, agents and MCP for Java applications.
- **Cloud** — Annotation-based application development with compile-time generated routes and regular bean wiring, avoiding runtime annotation scanning for those paths.

Learn more: [Core](https://smartboot.tech/feat/server/) · [AI](https://smartboot.tech/feat/ai/) · [Cloud](https://smartboot.tech/feat/cloud/)

---

<a id="quick-start"></a>

## Quick Start

Run your first HTTP server with Feat Core. Requires JDK 8+ and Maven 3.6+.

Add the dependency:

```xml
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-core</artifactId>
    <version>2.5.0</version>
</dependency>
```

Create and run `HelloWorld.java`:

```java
import tech.smartboot.feat.Feat;

public class HelloWorld {
    public static void main(String[] args) {
        Feat.httpServer()
            .httpHandler(request -> request.getResponse().write("Hello World"))
            .listen(8081);
    }
}
```

Verify:

```bash
curl http://localhost:8081
# Hello World
```

No Servlet container. No extra framework configuration.

Ready to build an application? Start with the [Feat Cloud guide](https://smartboot.tech/feat/cloud/). For more complete projects, see the [demo directory](https://github.com/smartboot/feat/tree/master/demo).

## Performance

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-performance-en.svg" alt="Feat HTTP benchmark: requests per second and average latency" width="100%"/>
</p>

wrk · 4 threads · 100 connections · 60 seconds · simple HTTP endpoint. All four frameworks reported 0% errors in this run. These are benchmark results, not production performance guarantees; see the [full methodology and report](https://smartboot.tech/feat/appendix/benchmark/).

## Resources

- [Official documentation](https://smartboot.tech/feat/) · [Version history](https://smartboot.tech/feat/guides/version_history/)
- [AI coding guide](AGENTS.md) · [llms.txt](llms.txt)
- [GitHub Issues](https://github.com/smartboot/feat/issues) · [Gitee Issues](https://gitee.com/smartboot/feat/issues)
- [Contributing guide](CONTRIBUTING.md) · [Enterprise licensing](https://smartboot.tech/feat/sponsors/)

## License

Feat Core and Feat AI are licensed under [Apache License 2.0](LICENSE). Feat Cloud uses a sponsorship-based licensing model; enterprises must obtain a Feat Cloud License through [project sponsorship](https://smartboot.tech/feat/sponsors/).

<p align="center"><strong>Build lean. Run fast. Think ahead.</strong></p>
