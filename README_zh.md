# Feat

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-hero.svg" alt="Feat — 轻装构建，快速运行，面向 AI 时代" width="100%"/>
</p>

<p align="center">
  <strong>面向 HTTP 服务与 AI 原生应用的轻量 Java 基础设施。</strong><br/>
  从网络 I/O 到模型、Agent，再到编译期应用装配，一套轻量技术栈贯通。
</p>

<p align="center">
  <a href="#quick-start">30 秒开始体验 ↓</a> ·
  <a href="https://github.com/smartboot/feat/tree/master/demo">浏览完整示例</a> ·
  <a href="README.md">English</a> ·
  <a href="https://smartboot.tech/feat/">官方文档</a> ·
  <a href="https://smartboot.tech/feat/guides/version_history/">2.5.0 版本说明</a> ·
  <a href="https://central.sonatype.com/artifact/tech.smartboot.feat/feat-core">Maven Central</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Core%20%26%20AI-Apache%202.0-blue.svg" alt="Core and AI Apache 2.0"/>
  <a href="https://deepwiki.com/smartboot/feat"><img src="https://deepwiki.com/badge.svg" alt="Ask DeepWiki"/></a>
</p>

## 不再堆叠一套笨重的技术栈

Feat 想解决的是一个简单的问题：**让运行时保持轻量，把更多工作前移到编译期，并让 AI 成为应用架构的一部分。**

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-architecture-zh.svg" alt="Feat 架构：Core、AI 与 Cloud" width="100%"/>
</p>

按需了解各层能力：[Core — HTTP 与网络服务](https://smartboot.tech/feat/server/) · [AI — 模型、Agent 与 MCP](https://smartboot.tech/feat/ai/) · [Cloud — 应用开发](https://smartboot.tech/feat/cloud/)

模块依赖方向为 **Core → AI → Cloud**。可以单独使用 Core，也可以按需加入 AI 能力，或基于 Cloud 构建业务应用。

### Feat 有什么不同

- **编译期完成，而不是运行时扫描。** Feat Cloud 在编译期生成路由和常规 Bean 装配代码，相关路径无需运行时注解扫描。
- **以 AIO 为网络基础。** 基于 smart-socket 构建轻量 HTTP 技术栈，支持 HTTP/1.0、HTTP/1.1、HTTP/2、WebSocket 与 SSE。
- **AI 是架构能力，而不是外挂。** Feat AI 将模型接入、工具调用、Agent 和 MCP 带入 Java 应用技术栈，而不只是辅助生成代码。

> **2.5.0 · 2026 年 12 月 19 日** — 支持 OpenAI Responses API，新增孵化中的 Agent Harness，支持 MCP 2025-11-25（兼容 2025-06-18），并增强 HTTP 安全与流式响应。Feat Cloud 方法拦截器存在破坏性变更，升级前请先阅读[版本说明](https://smartboot.tech/feat/guides/version_history/)。

---

<a id="quick-start"></a>

## 快速开始 — Feat Core

**先别急着读完文档，跑起第一个 HTTP 服务。** 如果本机已经安装 JDK 8+ 和 Maven 3.6+，只需把下面的依赖加入 Maven 工程，创建一个 Java 类并运行 main 方法。

这段代码直接使用 Feat Core，不需要 Servlet 容器，也不需要额外的框架配置：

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

运行 main 方法后，在终端执行：

```bash
curl http://localhost:8081
# Hello World
```

**到这里，HTTP 服务已经跑起来了。** 想看更多路由、请求处理和协议能力，继续阅读 [Core 快速开始](https://smartboot.tech/feat/server/)；想看完整工程，直接进入 [Demo 示例目录](https://github.com/smartboot/feat/tree/master/demo)。

### 注解式开发（Feat Cloud）

Feat Cloud 采用编译期代码生成。企业使用需通过[项目赞助](https://smartboot.tech/feat/sponsors/)获取 Feat Cloud License。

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

**Maven 依赖：**

```xml
<!-- 运行期依赖 -->
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-cloud</artifactId>
    <version>2.5.0</version>
</dependency>

<!-- 编译期转码 -->
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-cloud-starter</artifactId>
    <version>2.5.0</version>
    <scope>provided</scope>
</dependency>
```

---

## 性能测试

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-performance-zh.svg" alt="Feat HTTP 性能测试：每秒请求数与平均延迟" width="100%"/>
</p>

**测试条件：** wrk · 4 线程 · 100 连接 · 持续 60 秒 · 简单 HTTP 接口。本次测试中四个框架的错误率均为 0%。

这些数据只反映本次 Hello World 基准测试，不代表生产环境吞吐量或延迟承诺。硬件、运行时版本、调优方式和实际业务负载都会影响结果。测试方法与限制请参阅[完整性能报告](https://smartboot.tech/feat/appendix/benchmark/)。

## 文档与社区

### 📚 学习资源

- **[官方文档](https://smartboot.tech/feat)**：详细的使用指南和API参考
- **[示例项目](https://github.com/smartboot/feat/tree/master/demo)**：各种场景的实际应用示例
- **[性能测试报告](https://smartboot.tech/feat/appendix/benchmark/)**：了解Feat的性能优势
- **[Ruoyi-Feat](https://gitee.com/xcmrfc-thanos/ruoyi-feat)**：社区提供的若依（Ruoyi）框架适配，助力企业级后台管理快速上手
- **[给 AI 编程助手用的约定](AGENTS.md)**：Claude Code / Codex / Cursor 生成 Feat 代码时的规则，以及照搬 Spring 会踩的坑
- **[llms.txt](llms.txt)**：机器可读文档入口（[全量文本](https://smartboot.tech/feat/llms-full.txt)）

### 💬 获取支持

- **[GitHub Issues](https://github.com/smartboot/feat/issues)**：报告问题或提出功能建议
- **[Gitee Issues](https://gitee.com/smartboot/feat/issues)**：国内用户的问题反馈渠道
- **[企业授权方案](https://smartboot.tech/feat/sponsors/)**：助力高效开发，赋能企业成长

### 🤝 参与贡献

我们欢迎各种形式的贡献：

- **提交问题**：帮助我们发现并修复问题
- **改进文档**：使文档更加清晰和完整
- **贡献代码**：实现新功能或修复已知问题
- **分享经验**：在社区中分享您使用Feat的经验和最佳实践

贡献前请阅读我们的[贡献指南](CONTRIBUTING.md)。

## 许可证

Feat Core 与 Feat AI 使用 [Apache License 2.0](LICENSE)。Feat Cloud 采用赞助授权模式，企业使用 Feat Cloud 需通过项目赞助获取 Feat Cloud License；具体适用范围与使用方式以实际发放的授权信息为准。详见[赞助支持](https://smartboot.tech/feat/sponsors/)。

---

<p align="center"><strong>轻装构建，快速运行，面向 AI 时代。</strong></p>
<p align="center">如果 Feat 帮你交付了一个项目，欢迎点亮 ⭐，也欢迎分享你的实践。</p>