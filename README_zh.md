[//]: # (<img src="feat_rect_logo.svg" width="20%" height="20%"/>)



# <img src="https://smartboot.tech/feat/_astro/feat_logo_v2.oO6h6Mx4.svg" width="80" height="80"/> Feat - 高性能Java Web服务框架 [![Core and AI License](https://img.shields.io/badge/Core%20%26%20AI-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0) [![Ask DeepWiki](https://deepwiki.com/badge.svg)](https://deepwiki.com/smartboot/feat)

Feat 是一个现代化 Java 服务开发框架。

它提供接近 Spring Boot 的业务开发体验，同时采用非 Servlet 架构，并将路由和常规 Bean 装配等可提前确定的工作放到编译期生成，减少对应路径上的运行时扫描与装配开销。

如果你正在思考：

- 为什么 Java 服务必须消耗数百 MB 内存？
- 为什么修改一行代码需要等待数秒重启？
- 为什么 Native Image 仍然如此复杂？
- 为什么 Go 正在抢占云原生时代的后端市场？

Feat 希望给出另一种答案。

> ⭐ 如果你认可这种方向，请给项目点一个 Star。

![](https://smartboot.tech/feat/_astro/performance.CFU-P238.svg)

### 🚀 Feat 的企业价值

| 优势              | 描述                              |
|-----------------|---------------------------------|
| **Core / AI** | 采用 Apache 2.0，开发者和企业可按协议使用、修改和分发 |
| **Cloud** | 采用赞助授权模式，企业使用需通过项目赞助获取 Feat Cloud License |
| **编译期装配** | 路由与常规 Bean 装配代码由构建阶段生成 |
| **轻量运行时** | 基于 Feat Core HTTP Server，不依赖 Servlet 容器 |

---

### 📦 三方包依赖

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

所有依赖均采用最新稳定版本，确保安全性和性能的最优表现。

---

## 快速开始

### Hello World (Feat Cloud)

使用 Feat Cloud 创建一个简单的注解式 Web 应用：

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
    <version>2.4.2-SNAPSHOT</version>
</dependency>

<!-- 编译期转码 -->
<dependency>
    <groupId>tech.smartboot.feat</groupId>
    <artifactId>feat-cloud-starter</artifactId>
    <version>2.4.2-SNAPSHOT</version>
    <scope>provided</scope>
</dependency>
```

---

## 性能对比

与其他主流Java框架相比，Feat在以下方面表现卓越：

| 指标    | Feat   | Spring Boot | Vert.x |
|-------|--------|-------------|--------|
| 启动时间  | <100ms | ~700ms      | ~500ms |
| 内存占用  | 低      | 高           | 中      |
| 每秒请求数 | 高      | 中           | 高      |
| 响应延迟  | 极低     | 中           | 低      |

## 文档与社区

### 📚 学习资源

- **[官方文档](https://smartboot.tech/feat)**：详细的使用指南和API参考
- **[示例项目](https://gitee.com/smartboot/feat/tree/master/feat-test)**：各种场景的实际应用示例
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

<p align="center">Feat - 为云原生时代打造的超音速Java框架</p>
<p align="center">高性能 • 低资源消耗 • 开发者友好</p>