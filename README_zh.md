# <img src="https://raw.githubusercontent.com/smartboot/feat/master/pages/public/feat-mark.svg" width="52" height="52" alt="Feat 标志"/> Feat

**轻量 Java 应用框架，从 HTTP 服务到 AI 应用。**

[English](README.md) · [官方文档](https://smartboot.tech/feat/) · [2.5.0 版本说明](https://smartboot.tech/feat/guides/version_history/) · [Maven Central](https://central.sonatype.com/artifact/tech.smartboot.feat/feat-core)

[![Core and AI License](https://img.shields.io/badge/Core%20%26%20AI-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0) [![Ask DeepWiki](https://deepwiki.com/badge.svg)](https://deepwiki.com/smartboot/feat)

Feat 将基于 Java AIO 的 HTTP 底座、编译期生成的注解式开发模型，以及 AI 模型与 Agent 接入能力结合起来。你可以按应用场景选择需要的模块。

| 模块 | 适用场景 | 授权 |
|---|---|---|
| [Feat Core](https://smartboot.tech/feat/server/) | HTTP 服务、客户端及底层网络应用 | Apache 2.0 |
| [Feat AI](https://smartboot.tech/feat/ai/) | 模型接入、流式对话、工具调用、Agent 与 MCP 服务 | Apache 2.0 |
| [Feat Cloud](https://smartboot.tech/feat/cloud/) | 注解式业务应用；路由与常规 Bean 装配在编译期生成 | 赞助授权 |

**2.5.0（2026 年 12 月 19 日发布）：** HTTP 安全加固、流式响应增强、OpenAI Responses API 支持、孵化中的 Agent Harness，以及 MCP 2025-11-25 支持（兼容 2025-06-18）。Feat Cloud 方法拦截器含破坏性变更，升级前请阅读[版本历史](https://smartboot.tech/feat/guides/version_history/)。

如果 Feat 对你有帮助，欢迎 Star 项目或分享使用体验。

## 快速开始 — Feat Core

从采用 Apache 2.0 的 HTTP 服务端开始体验。环境要求：JDK 8+、Maven 3.6+。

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

在 Java 工程中运行 main 方法，访问 `http://localhost:8081`（或执行 `curl http://localhost:8081`）。详见 [Core 快速开始](https://smartboot.tech/feat/server/)。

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

[性能报告](https://smartboot.tech/feat/appendix/benchmark/) 使用 wrk 对简单 HTTP 接口进行测试：4 线程、100 连接、持续 60 秒。

| Hello World | 每秒请求数 | 平均延迟 |
|---|---:|---:|
| Feat | 158,588 | 0.83 ms |
| Vert.x | 84,843 | 1.29 ms |
| Quarkus | 80,539 | 1.55 ms |
| Spring Boot | 39,952 | 3.87 ms |

本组测试报告中四个框架的错误率均为 0%。结果仅代表简单请求路径，不等于真实业务性能或成本保证，详见完整报告的解读与限制。

## 📦 三方包依赖

Feat 框架各模块的主要三方包依赖如下：

<table>
<thead>
<tr>
<th>模块</th>
<th>依赖包</th>
<th>依赖形式</th>
<th>说明</th>
</tr>
</thead>
<tbody>
<tr>
<td rowspan="2">Feat Core</td>
<td><a href="https://gitee.com/smartboot/smart-socket" target="_blank">smart-socket</a></td>
<td>运行时</td>
<td>基于Java AIO的网络通信框架</td>
</tr>
<tr>
<td><a href="https://gitee.com/alibaba/fastjson2" target="_blank">fastjson2</a></td>
<td>运行时</td>
<td>阿里巴巴的JSON处理库</td>
</tr>
<tr>
<td rowspan="2">Feat Cloud</td>
<td><a href="https://github.com/mybatis/mybatis-3" target="_blank">mybatis</a></td>
<td>编译时</td>
<td>优秀的持久层框架</td>
</tr>
<tr>
<td><a href="https://github.com/snakeyaml/snakeyaml" target="_blank">snakeyaml</a></td>
<td>编译时</td>
<td>YAML配置文件解析库</td>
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

<p align="center">Feat — 面向 Web 与 AI 应用的轻量 Java 基础设施</p>
<p align="center">高性能 • 低资源消耗 • 开发者友好</p>