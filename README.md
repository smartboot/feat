# <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-mark.svg" width="52" height="52" alt="Feat logo"/> Feat

**A lightweight Java framework for HTTP services and AI applications.**

[中文](README_zh.md) · [Documentation](https://smartboot.tech/feat/) · [What's new in 2.5.0](https://smartboot.tech/feat/guides/version_history/) · [Maven Central](https://central.sonatype.com/artifact/tech.smartboot.feat/feat-core)

[![Core and AI License](https://img.shields.io/badge/Core%20%26%20AI-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0) [![Ask DeepWiki](https://deepwiki.com/badge.svg)](https://deepwiki.com/smartboot/feat)

Feat combines a Java AIO-based HTTP stack, an annotation-based development model with compile-time generation, and model and agent integration. Choose the modules that fit your application.

| Module | What you can build | License |
|---|---|---|
| [Feat Core](https://smartboot.tech/feat/server/) | HTTP servers, clients and low-level networking services | Apache 2.0 |
| [Feat AI](https://smartboot.tech/feat/ai/) | Model integrations, streaming, tools, agents and MCP services | Apache 2.0 |
| [Feat Cloud](https://smartboot.tech/feat/cloud/) | Annotation-based business applications; routes and regular bean wiring generated at compile time | Sponsorship-based license |

**New in 2.5.0 (December 19, 2026):** HTTP security hardening, improved streaming responses, OpenAI Responses API support, an incubating Agent Harness, and MCP 2025-11-25 support (also compatible with 2025-06-18). Feat Cloud method interceptors include breaking changes; read the [upgrade notes](https://smartboot.tech/feat/guides/version_history/) first.

If Feat is useful to you, consider starring the project or sharing your experience.

## Quick Start — Feat Core

Start with the Apache 2.0-licensed HTTP server. Requires JDK 8+ and Maven 3.6+.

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

Run the main method in your Java project and visit `http://localhost:8081` (or run `curl http://localhost:8081`). See the [full Core quick start](https://smartboot.tech/feat/server/).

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

The [benchmark report](https://smartboot.tech/feat/appendix/benchmark/) compares lightweight HTTP endpoints using wrk: 4 threads, 100 connections, 60 seconds.

| Hello World | Requests/s | Average latency |
|---|---:|---:|
| Feat | 158,588 | 0.83 ms |
| Vert.x | 84,843 | 1.29 ms |
| Quarkus | 80,539 | 1.55 ms |
| Spring Boot | 39,952 | 3.87 ms |

All four reported 0% errors in this test. These are simple-endpoint results, not guarantees for production workloads; see the report for interpretation and limitations.

## 📦 Third-party Package Dependencies

The main third-party package dependencies for each module in the Feat framework are as follows:

<table>
<thead>
<tr>
<th>Module</th>
<th>Dependency</th>
<th>Type</th>
<th>Description</th>
</tr>
</thead>
<tbody>
<tr>
<td rowspan="2">Feat Core</td>
<td><a href="https://gitee.com/smartboot/smart-socket" target="_blank">smart-socket</a></td>
<td>Runtime</td>
<td>A Java AIO-based network communication framework</td>
</tr>
<tr>
<td><a href="https://gitee.com/alibaba/fastjson2" target="_blank">fastjson2</a></td>
<td>Runtime</td>
<td>Alibaba's JSON processing library</td>
</tr>
<tr>
<td rowspan="2">Feat Cloud</td>
<td><a href="https://github.com/mybatis/mybatis-3" target="_blank">mybatis</a></td>
<td>Compile-time</td>
<td>An excellent persistence layer framework</td>
</tr>
<tr>
<td><a href="https://github.com/snakeyaml/snakeyaml" target="_blank">snakeyaml</a></td>
<td>Compile-time</td>
<td>YAML configuration file parsing library</td>
</tr>
<tr>
<td rowspan="2">Feat AI</td>
<td>-</td>
<td>-</td>
<td>-</td>
</tr>
</tbody>
</table>

---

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

<p align="center">Feat — Lightweight Java infrastructure for web and AI applications</p>
<p align="center">High Performance • Low Resource Consumption • Developer Friendly</p>