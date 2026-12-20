# Feat

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-hero.svg" alt="Feat — 轻装构建，快速运行，面向 AI 时代" width="100%"/>
</p>

<p align="center">
  <strong>面向 HTTP 服务与 AI 原生应用的轻量 Java 基础设施。</strong><br/>
  从网络 I/O 到模型、Agent，再到编译期应用装配。
</p>

<p align="center">
  <a href="#quick-start">30 秒开始体验 ↓</a> ·
  <a href="https://smartboot.tech/feat/">官方文档</a> ·
  <a href="https://github.com/smartboot/feat/tree/master/demo">完整示例</a> ·
  <a href="README.md">English</a>
</p>

## 一套技术栈，三个层次

让运行时保持轻量，把应用装配前移到编译期，并让 AI 成为 Java 应用架构的一部分。

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-architecture-zh.svg" alt="Feat 架构：Core、AI 与 Cloud" width="100%"/>
</p>

模块依赖方向为 **Core → AI → Cloud**。各层可以独立使用，也可以随着应用需求组合。

- **Core** — 基于 smart-socket AIO 的轻量 HTTP 与网络基础设施，支持 HTTP/1.0、HTTP/1.1、HTTP/2、WebSocket 和 SSE。
- **AI** — 为 Java 应用提供模型接入、工具调用、Agent 与 MCP 能力。
- **Cloud** — 注解式应用开发，在编译期生成路由和常规 Bean 装配代码，相关路径无需运行时注解扫描。

深入了解：[Core](https://smartboot.tech/feat/server/) · [AI](https://smartboot.tech/feat/ai/) · [Cloud](https://smartboot.tech/feat/cloud/)

---

<a id="quick-start"></a>

## 快速开始

使用 Feat Core 启动第一个 HTTP 服务。需要 JDK 8+ 和 Maven 3.6+。

添加 Maven 依赖：

```xml
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-core</artifactId>
    <version>2.5.0</version>
</dependency>
```

创建并运行 `HelloWorld.java`：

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

验证服务：

```bash
curl http://localhost:8081
# Hello World
```

不需要 Servlet 容器，也不需要额外的框架配置。

准备构建完整应用？从 [Feat Cloud 使用指南](https://smartboot.tech/feat/cloud/) 开始；更多工程示例见 [Demo 目录](https://github.com/smartboot/feat/tree/master/demo)。

## 性能测试

<p align="center">
  <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-readme-performance-zh.svg" alt="Feat HTTP 性能测试：每秒请求数与平均延迟" width="100%"/>
</p>

wrk · 4 线程 · 100 连接 · 60 秒 · 简单 HTTP 接口。本次测试中四个框架错误率均为 0%。数据仅代表该基准测试，不构成生产环境性能承诺；测试方法与完整报告见[性能报告](https://smartboot.tech/feat/appendix/benchmark/)。

## 资源与社区

- [官方文档](https://smartboot.tech/feat/) · [版本说明](https://smartboot.tech/feat/guides/version_history/)
- [AI 编程助手约定](AGENTS.md) · [llms.txt](llms.txt)
- [GitHub Issues](https://github.com/smartboot/feat/issues) · [Gitee Issues](https://gitee.com/smartboot/feat/issues)
- [贡献指南](CONTRIBUTING.md) · [企业授权](https://smartboot.tech/feat/sponsors/)

## 许可证

Feat Core 与 Feat AI 使用 [Apache License 2.0](LICENSE)。Feat Cloud 采用赞助授权模式，企业使用需通过[项目赞助](https://smartboot.tech/feat/sponsors/)获取 Feat Cloud License。

<p align="center"><strong>轻装构建，快速运行，面向 AI 时代。</strong></p>
