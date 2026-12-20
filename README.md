# Feat

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-hero.svg" alt="Feat — Build lean. Run fast. Think ahead." width="100%"/>
</p>

<p align="center">
  <strong>A lightweight Java foundation for HTTP services and AI-native applications.</strong><br/>
  One compact stack. From network I/O to models, agents and compile-time application wiring.
</p>

<p align="center">
  <a href="#quick-start">Try it in 30 seconds ↓</a> ·
  <a href="https://github.com/smartboot/feat/tree/master/demo">Explore runnable demos</a> ·
  <a href="README_zh.md">简体中文</a> ·
  <a href="https://smartboot.tech/feat/">Documentation</a> ·
  <a href="https://smartboot.tech/feat/guides/version_history/">What's new in 2.5.0</a> ·
  <a href="https://central.sonatype.com/artifact/tech.smartboot.feat/feat-core">Maven Central</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Core%20%26%20AI-Apache%202.0-blue.svg" alt="Core and AI Apache 2.0"/>
  <a href="https://deepwiki.com/smartboot/feat"><img src="https://deepwiki.com/badge.svg" alt="Ask DeepWiki"/></a>
</p>

## Not another heavyweight stack

Feat is built around a simple idea: **keep the runtime small, move more work to compile time, and make AI a first-class part of the application stack.**

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-architecture-en.svg" alt="Feat architecture: Core, AI and Cloud" width="100%"/>
</p>

Explore each layer: [Core — HTTP & networking](https://smartboot.tech/feat/server/) · [AI — models, agents & MCP](https://smartboot.tech/feat/ai/) · [Cloud — application development](https://smartboot.tech/feat/cloud/)

The dependency direction is **Core → AI → Cloud**. Use Core on its own, add AI capabilities when needed, or build a business application on Cloud.

### What makes Feat different

- **Compile-time, not runtime guesswork.** Feat Cloud generates routes and regular bean wiring during compilation, avoiding runtime annotation scanning for those paths.
- **AIO at the foundation.** A compact HTTP stack built on smart-socket, with HTTP/1.0, HTTP/1.1, HTTP/2, WebSocket and SSE support.
- **AI belongs in the architecture.** Feat AI brings model integration, tool calling, agents and MCP into the Java application stack—not just code generation assistance.

> **2.5.0 · December 19, 2026** — OpenAI Responses API support, an incubating Agent Harness, MCP 2025-11-25 support (also compatible with 2025-06-18), HTTP security hardening and streaming improvements. Feat Cloud method interceptors include breaking changes; read the [upgrade notes](https://smartboot.tech/feat/guides/version_history/) before upgrading.

---

<a id="quick-start"></a>

## Quick Start — Feat Core

**Don't read the whole manual first. Get an HTTP server running.** If you already have JDK 8+ and Maven 3.6+, add the dependency below to a Maven project, create one Java class and run its main method.

This uses Feat Core directly—no Servlet container and no extra framework configuration:

```xml
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-core</artifactId>
    <version>2.5.0</version>
</dependency>
```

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

Run the main method, then verify it from your terminal:

```bash
curl http://localhost:8081
# Hello World
```

**That's it: your HTTP server is running.** Explore routing, request handling and protocol features in the [Core quick start](https://smartboot.tech/feat/server/), or browse the [runnable demo projects](https://github.com/smartboot/feat/tree/master/demo).

### Annotation-based development (Feat Cloud)

Feat Cloud uses compile-time code generation. Enterprise use requires a Feat Cloud License through [project sponsorship](https://smartboot.tech/feat/sponsors/).

```java
import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.RequestMapping;

@Controller
public class HelloWorld {

    @RequestMapping("/hello")
    public String hello() {
        return "Hello, World!";
    }

    public static void main(String[] args) {
        FeatCloud.cloudServer().listen();
    }
}
```

**Maven Dependencies:**

```xml
<!-- Runtime -->
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-cloud</artifactId>
    <version>2.5.0</version>
</dependency>

<!-- Compile-time code generation -->
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-cloud-starter</artifactId>
    <version>2.5.0</version>
    <scope>provided</scope>
</dependency>
```

---

## Performance

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-performance-en.svg" alt="Feat HTTP benchmark: requests per second and average latency" width="100%"/>
</p>

**Test setup:** wrk · 4 threads · 100 connections · 60 seconds · simple HTTP endpoint. All four frameworks reported 0% errors in this run.

These figures describe this specific Hello World benchmark, not a prediction of production throughput or latency. Hardware, runtime versions, tuning and application workloads affect results. Read the [full benchmark report](https://smartboot.tech/feat/appendix/benchmark/) for methodology and limitations.

## Documentation & Community

### 📚 Learning Resources

- **[Official Documentation](https://smartboot.tech/feat)**: Detailed usage guides and API references
- **[Sample Projects](https://github.com/smartboot/feat/tree/master/demo)**: Practical examples across various scenarios
- **[Performance Test Reports](https://smartboot.tech/feat/appendix/benchmark/)**: Understand Feat's performance advantages
- **[For AI coding agents](AGENTS.md)**: Rules for Claude Code / Codex / Cursor, including the Spring habits that break Feat code
- **[llms.txt](llms.txt)**: Machine-readable documentation entry point ([full text](https://smartboot.tech/feat/llms-full.txt))

### 💬 Getting Support

- **[GitHub Issues](https://github.com/smartboot/feat/issues)**: Report issues or suggest new features
- **[Gitee Issues](https://gitee.com/smartboot/feat/issues)**: Domestic user feedback channel
- **[Enterprise Licensing Solutions](https://smartboot.tech/feat/sponsors/)**: Empowering efficient development and enterprise growth

### 🤝 Contributing

We welcome contributions in all forms:

- **Report Issues**: Help us identify and fix bugs
- **Improve Documentation**: Make documentation clearer and more complete
- **Contribute Code**: Implement new features or fix known issues
- **Share Experience**: Share your experiences and best practices using Feat within the community

Please read our [Contribution Guide](CONTRIBUTING.md) before contributing.

---

## License

Feat Core and Feat AI are licensed under the [Apache License 2.0](LICENSE). Feat Cloud uses a sponsorship-based licensing model: enterprises using Feat Cloud must obtain a Feat Cloud License through project sponsorship. The applicable scope and usage terms are defined by the license issued by the project. See [Sponsorship](https://smartboot.tech/feat/sponsors/).

---

<p align="center"><strong>Build lean. Run fast. Think ahead.</strong></p>
<p align="center">If Feat helps you ship something, leave a ⭐ or tell us what you built.</p>