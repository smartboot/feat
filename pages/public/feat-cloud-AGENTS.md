# AGENTS.md — Feat Cloud 应用项目

本文件是**应用项目**的 AI 编程约定，不是 Feat 框架源码仓库的贡献者指南。请在修改代码前阅读，并在项目演进时持续更新。

## 官方知识来源

- 文档索引：https://smartboot.tech/feat/llms.txt
- 全量文档：https://smartboot.tech/feat/llms-full.txt
- Feat Cloud 快速开始：https://smartboot.tech/feat/cloud/
- 第一个业务应用：https://smartboot.tech/feat/building/first-business-application/
- AI 辅助开发指南：https://smartboot.tech/feat/building/ai-coding-guide/

先查官方文档，再按需查当前版本源码。不要根据 Spring Boot、Spring MVC 或其他框架的经验推断 Feat API。文档和源码都无法确认时，明确指出未知，不要编造注解、方法、配置键或依赖。

## 产品与授权边界

- 本项目使用 Feat Cloud 编写业务应用。Feat Core 是底层 HTTP 能力；Feat AI 提供模型和工具相关能力；不要混用 Core 与 Cloud 的编程模型。
- Feat Core 与 Feat AI 采用 Apache 2.0。
- Feat Cloud 采用赞助授权模式，企业使用需通过项目赞助获取 Feat Cloud License。
- 不得删除、跳过、伪造或绕过 License 校验。授权安排应在项目评估阶段确认。

## 开始任务前

1. 阅读本文件和项目 README。
2. 检查 `pom.xml`，确认 JDK、Maven、Feat 版本、依赖 scope。
3. 检查已有代码、`feat.yml`、Profile、数据库和测试结构。
4. 阅读与任务直接相关的官方文档章节。
5. 先说明实现计划、涉及文件和验证方式；不要在不了解现有结构时重建项目。

使用已经发布且彼此一致的 Feat 依赖版本。不要把仓库开发分支的 SNAPSHOT 当作正式发布版本，也不要混用不同版本的 `feat-cloud` 与 `feat-cloud-starter`。

## Feat Cloud 编码规则

- Controller 使用 `@Controller`，类级前缀写在 `@Controller("users")`。`@RequestMapping` 只标在方法上，省略 `method` 不限制 HTTP 方法，按接口契约指定 `RequestMethod`。
- 不要使用不存在的 Spring 注解：`@RestController`、`@GetMapping`、`@PostMapping`、`@PathVariable`、`@RequestParam`、`@Service`、`@Component`、`@Repository`、`@Configuration`。
- 路径参数使用 `@PathParam("id")`，路径写 `/:id` 或 `/{id}`。类型限 `String`、`int/Integer`、`long/Long`，数值转换失败可能得到 0。
- Controller 的查询、表单和 JSON 字段用 `tech.smartboot.feat.cloud.annotation.Param`。同一方法可声明 `tech.smartboot.feat.core.server.Session`。Mapper 的同名注解来自 `org.apache.ibatis.annotations.Param`。
- Bean 使用 `@Bean`。依赖注入使用字段 `@Autowired`，注解放字段上，不放 setter 或构造方法上。
- 为 `@Autowired` 字段提供同名、同类型 setter，便于生成代码直接调用；字段名按 Bean 名称匹配，不是按类型自动匹配。
- `@Value("${app.name}")` 读取合并后的 YAML 路径，提供匹配的 setter。`@Value("app.name")` 会被 AOT 处理器拒绝。默认文件在 `feat.yml` 与 `feat.yaml` 中选一份，前者优先。
- 方法拦截器是**实现了 `tech.smartboot.feat.cloud.interceptor.MethodInterceptor` 接口的普通 `@Bean`**，环绕逻辑写在 `intercept(InvocationContext)` 方法中；禁止使用 Jakarta 的 `@Interceptor` / `@AroundInvoke` 注解或 Spring 的 `@Aspect` / `ProceedingJoinPoint`。
- 拦截器通过 `@Interceptors(XxxInterceptor.class)` 绑定到 Bean 或 Controller 的类/方法上；数组顺序即进入顺序。业务代码不应感知拦截器实现类的场景用注解绑定：`@InterceptorBinding(XxxInterceptor.class)` 标注在触发注解上，Bean 的类/方法标注该注解即自动进入拦截链（绑定拦截器在同层级先于 `@Interceptors` 声明执行）。
- 拦截器全局单例：字段不要存放请求级数据，请求态从 `InvocationContext` 读取。
- 拦截器与被拦截 Bean 必须是顶层类，且被拦截类不能声明为 `final`（AOT 通过生成子类实现拦截）；注入字段和被拦截方法声明在 Bean 类本身，父类声明的不生效。自调用（`this.otherMethod()`）会进入拦截链。`@Interceptors` 引用的类未实现 `MethodInterceptor` 时编译期直接报错。
- 修改拦截器声明或 `@Interceptors` 后必须重新编译，AOT 生成代码不会在运行时自动更新。
- 使用 `feat.yml`、`feat-dev.yml`、`feat-prod.yml` 等 Feat 配置文件，不要创建 Spring 的 `application.yml` 作为 Feat 配置。
- 不要引入 Servlet API；需要请求上下文时，使用 `tech.smartboot.feat.router.Context` 的 `context.Request` 和 `context.Response`。
- 状态码使用 `setHttpStatus(HttpStatus.CREATED)` 或 `setHttpStatus(int, String)`。`RestResult.fail(...)` 表达业务失败，单独验证 HTTP 状态。
- 不要假设存在 `@ControllerAdvice`、`@ExceptionHandler`、`ResponseEntity`、Spring Security 或 Spring Boot Starter。
- Controller 处理 HTTP 输入输出，业务规则放在 Service；按项目实际复杂度组织包，不要为了形式增加无意义的抽象层。
- 不硬编码密码、Token、数据库凭据或生产密钥。

## 涉及登录和数据归属时

- 先约定 HTTP 状态、`success`、失败时 `data` 的类型，以及已登录后再次认证失败对旧会话的影响。
- 认证通过后写入 Session，读写数据时从会话取用户标识。列表按用户过滤，详情、更新、删除同时限定用户和记录 ID，检查影响行数。
- 使用两个独立 Cookie 容器。让 B 拿 A 的真实 ID 查、删，再由 A 复查。退出后重放旧 Cookie，重启后重新登录验证持久化。

## 编译期生成与验证

Feat Cloud 会在编译期处理注解和配置，生成运行时加载的服务代码。

修改 Controller、Bean、注入声明或 `feat.yml` 后，执行：

```bash
mvn clean compile
```

验证时至少检查：

1. Maven 编译成功。
2. `target/generated-sources/annotations/` 中生成代码已更新。
3. 启动日志包含预期路由，Bean 装配成功。
4. 对关键接口执行 HTTP 请求，覆盖成功和失败路径。
5. 运行与本次修改相关的测试。

如果只执行了编译，不要声称运行和接口验证通过。若修改配置后结果未变化，先检查是否重新触发了注解处理器。

打包 Fat Jar 时，按官方部署文档保留并合并 `META-INF/services/tech.smartboot.feat.cloud.CloudService`，不要让 Shade 插件覆盖服务发现文件。

## 完成任务时

- 提供完整文件和实际修改摘要。
- 报告执行过的命令及真实结果。
- 列出未验证内容、已知限制和需要人工确认的安全决策。
- 若文档与源码不一致或发现 API 缺口，先查证并记录，不要把猜测写进项目。
