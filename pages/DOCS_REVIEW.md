# 文档站点评审记录

> 最近核对：2026-12-05  
> 范围：文档减法重构、主线阅读路径、源码/API 准确性与站内链接复核。本文区分已完成的检查、CI 结果和仍待人工验收的项目。

## 2026-12-05：方法拦截器 API 重构为接口形态

拦截器从 `@Interceptor` + `@AroundInvoke` 注解声明改为实现 `MethodInterceptor` 接口 + `@Bean`，`@Interceptors` 绑定不变。文档同步范围：

- `cloud/interceptor.mdx`：整篇改写为接口形态；新增「编译期校验」「拦截器是 Bean」（单例线程安全、无参构造、抽象父类模板模式、注入字段不继承）章节；对照表扩展为 Jakarta / Spring AOP / Feat 三列，并补入自调用行为（生成子类虚分派，自调用进入拦截链，已实测）。
- `practices/from-spring.mdx`：AOP 对照行改为接口写法。
- `guides/version_history.mdx`：v2.5.0 记入破坏性变更、编译期校验与 `autowired` 阶段链初始化；v2.3.0 历史条目保留原注解描述不改写。
- `pages/public/feat-cloud-AGENTS.md`：编码规则补拦截器硬约束（接口 + `@Bean`、禁止 jakarta/Spring AOP 写法、单例、顶层类、重新编译）。

源码侧同批修改：删除 `@Interceptor`、`@AroundInvoke`、`InterceptorSerializer` 与 `InterceptorFunction` 接口（调用链与拦截器集合直接使用 `MethodInterceptor`，该接口本身为函数式接口，lambda 注册能力保留）；注册逻辑下沉 `AbstractSerializer`——实现接口的 Bean 在 `serializeLoadBean` 注册，`AbstractSerializer` 保持原有内联扫描与局部变量结构，生成代码与旧版形态一致；实现接口的 Bean service 在 `FeatAnnotationProcessor` 中排到加载顺序最前，保证目标 Bean 解析拦截器链时拦截器已注册（`@Bean(order=0)` 目标 + 默认 order 拦截器实测通过）；拦截器校验采用启动期方案——`ApplicationContext#getInterceptor(Class)` 在解析时发现未注册即抛出带修复提示的 `FeatException`，不在 AOT 处理器中做编译期校验（避免处理器复杂化与跨模块盲区）；嵌套 Bean 类改为明确编译错误。

**验证状态：**`feat-test` demo 端到端验证通过（方法级、类级、类+方法合并、抽象父类、自调用、短路顺序、order=0 目标均符合预期）；未注册拦截器的负向测试编译通过、启动期抛出明确 `FeatException`。`mvn test -pl feat-test` 全量 158 项在 2026-12-05 22:02 全绿（其间一次 `HttpClientUrlTest` smart-socket 关闭竞态偶发错误重跑三次均绿；一次全量运行因本机 8080 被独立进程 `ferry.jar` 占用而出现网络类测试端口冲突，与本次改动无关）。Astro 构建（含 Mermaid 与新增表格）仍待 CI 验证；`llms.txt` 内容随源文件自动再生成。

## 当前结论

Router 文档曾在 PR #9 拆分为使用、匹配、拦截器和 Session 四个主题。本次文档减法重构将这四部分重新整合为一篇「Router 与请求处理」，按请求链路组织路由注册、匹配、拦截器、异步处理和 Session；只合并文档，不修改 Router 实现代码。

文档工程仍有一个构建可重复性问题：`pages/package.json` 与 `pages/package-lock.json` 的根依赖声明不一致，因此不应使用 `npm ci` 作为验证命令。GitHub Actions 使用当前工作流的安装方式构建；提交 `45fa9a3` 的 Astro build 已通过。由于锁文件漂移仍存在，不能据此推断 `npm ci` 可用。

## 已确认问题

### H2：Nacos 生产鉴权示例缺少完整的 Feat 注入链路

对照 `pages/src/content/docs/cloud/nacos.mdx`、`demo/nacos/pom.xml`、`demo/nacos/src/main/resources/feat.yml` 与当前 Bean 配置注入约定核对后，发现原生产鉴权提示只展示了向 Nacos `Properties` 写入 namespace、username、password，却没有展示这些变量如何从 Feat 配置注入；若直接照抄片段，三个变量没有来源。

已在 Nacos 文档补充 `@Value` 字段、setter、环境变量/JVM 参数示例，以及将值写入 `Properties` 的完整片段。另明确当前最小配置监听示例只保存原始文本，生产业务应先解析和校验新配置，再替换当前配置快照。

当前 `demo/nacos` 使用 Nacos Client 3.2.3，示例配置覆盖 Config、Naming 注册和发现参数。Demo 的 `docker-compose.yaml` 仅用于本地单机环境，不应被理解为已经完整配置了生产鉴权。


### H2：XXL-Job 集成文档与 Demo 版本及配置示例不一致

对照 `pages/src/content/docs/cloud/xxljob.mdx`、`demo/xxljob/pom.xml`、`demo/xxljob/src/main/resources/feat.yaml` 和 Demo 中的 `XxlJobConfig` / `Bootstrap` 核对后，发现文档依赖版本写为 2.4.0，而 Demo 使用 3.4.0；文档中的 `accessToken` 占位符键与 Demo 实际配置的 `xxljob.accessToken` 不一致，环境变量名称也因此不准确。

同时，文档示例遗漏了配置 Bean 和 Bootstrap 的 setter，`enabled` 字段类型与 Demo 不一致，日志记录器还错误地引用了 `XxlJobConfig.class`。已将文档示例对齐当前 Demo，并补全 setter/getter 与系统属性、环境变量说明。此项只修改文档，不改 Demo 或依赖版本。


### H3：文档站点 README 仍是初始化模板

当前 `pages/README.md` 仍保留 Astro Starlight Starter Kit 的默认介绍、StackBlitz/CodeSandbox/Netlify/Vercel 模板链接，以及“删除此文件”的提示。它没有说明 Feat 文档目录、开发命令、构建方式、文档维护约定或 Pages 部署流程，容易误导后续维护者。

已在本轮将其替换为 Feat 文档站点维护说明，补充目录结构、本地开发与构建命令、文档缺口台账入口、AI 文档索引检查要求和部署工作流位置。


### H1：package.json 与 package-lock.json 不一致

对照两个文件的根依赖声明，发现：

| 依赖 | package.json | package-lock.json |
|---|---|---|
| `astro-mermaid` | `^2.0.1` | `^1.3.1` |
| `starlight-llms-txt` | `^0.9.0` | `^0.7.0` |
| 贡献者插件 | `astro-contributors: ^0.8.0` | `starlight-contributor-list: ^0.3.0` |

这不是单纯的版本提示差异：根依赖名称也发生了变化。干净环境中的 `npm ci` 需要 package manifest 与 lockfile 保持一致，因此应先在具备 npm registry 访问能力的环境中重新生成锁文件，再执行安装和构建。

**处理建议**

1. 以当前 `pages/package.json` 为准，确认贡献者插件的实际使用与配置。
2. 在 Node/npm 版本符合项目要求的环境中运行 `npm install --package-lock-only` 或按项目约定重新生成 lockfile。
3. 执行 `npm ci` 与 `npm run build`。
4. 检查 Starlight 页面生成、站内链接及 `llms.txt` 输出。

在锁文件重新生成并通过 CI 前，不应手工猜测依赖树或声称构建已通过。

### H2：缺口台账中的 AOT 条目需要销账

`pages/DOCS_GAPS.md` 第 10 条仍将 `appendix/aot.mdx` 标记为待回写，并描述其大段内容仍在讲已删除的 `feat-cloud-aot-vm`。

本次读取当前 `pages/src/content/docs/appendix/aot.mdx`，页面已围绕 `feat-cloud-aot`、`feat-cloud-starter`、`CloudService`、`ServiceLoader` 和编译期生成流程展开，没有发现 `feat-cloud-aot-vm` 的旧模块叙述。因此台账状态与当前文件内容不一致，应更新为已回写，并在提交中记录对应依据。

### H1：Feat Cloud 赞助授权口径被误改

Feat Core 与 Feat AI 采用 Apache 2.0；Feat Cloud 则采用赞助授权模式，企业通过赞助获取 Feat Cloud License。此前 PR #35 将 Cloud 与 Core、AI 一并标记为 Apache 2.0，并把赞助描述为可选支持，改变了既有授权规则。这是文档修改错误，不能据此推导 Cloud 的商业授权政策已经改变。

本次恢复统一口径：首页、许可说明、Cloud 快速开始、全站 Cloud 提示、赞助页、支付弹窗和仓库根目录 `llms.txt` 均明确区分 Core / AI 的 Apache 2.0 授权与 Cloud 的赞助 License 模式。赞助后由项目方提供 Feat Cloud License，具体适用范围以实际发放的授权信息为准。

另需区分商业授权规则与当前代码校验实现：当前 `LicenseLoader` 在未配置 License 时不会主动阻止注解处理器生成代码。本次修复的是官网及机器可读文档中的授权说明，没有擅自改动编译器行为；是否需要进一步强化无 License 时的构建期校验，应作为独立的代码任务评估。

### H1：CloudOptions 与 Profile 文档边界需要更精确

对照 `CloudOptions`、`AbstractCloudService`、`CloudOptionsSerializer` 和 `FeatAnnotationProcessor` 核对后，修正以下表述：

- `setPackages(...)` 是启动时对已生成 `CloudService` 的包名前缀过滤，不会改变编译期注解处理器生成哪些服务；底层判断使用 `startsWith`，不是严格包边界。
- 外部 `registerBean` 先注册，名称若与生成的类级或方法级 Bean 冲突，会在启动时触发重复名称异常。
- `server.autoSSL`、`server.session.store-type` 和 `server.session.timeout` 由特殊分支读取，不经过通用 `${}` 解析；Redis 的 `address` 也按字面值写入。
- `@Value("${app.name}")` 的路径从合并后的 YAML 读取；只有 YAML 对应值自身是 `${ENV_NAME}` 时，才会继续按系统属性 / 环境变量规则解析。
- 当存在多套 profile 时，指定不存在的环境名不会回退默认环境；系统属性优先于环境变量。

同时补充 `@Value` 支持的字段类型，并修正 `AGENTS.md` 中把运行时服务过滤描述成编译期扫描的注释，以及“完全没有反射装配”的绝对化表述。

### H1：Controller 请求绑定与 Gzip 文档需要补充实现边界

对照 `ControllerSerializer`、`RequestMapping`、`Param`、`PathParam`、`Controller` 和 `AsyncResponse` 核对后，补充以下边界：

- `@RequestMapping.method` 默认空数组，代表不限制 HTTP 方法；文档示例若只面向 GET 等特定方法，应显式声明。
- `@Param` 根据 Content-Type 从查询 / 表单参数或 JSON 对象取值，不只是 query string。
- `@PathParam` 当前支持 String、int / Integer、long / Long；数值转换失败时默认返回 0。
- `server.gzip` 与 `server.gzipThreshold` 可全局开启压缩并覆盖 Controller 阈值；相关特殊配置不走通用 `${}` 解析。
- 异步示例必须保证任务异常时也完成 `AsyncResponse`，并恢复线程中断标记。

### H1：MyBatis 集成文档与当前 AOT 实现需要对齐

对照 `MybatisSerializer`、`MapperSerializer` 和 `demo/mybatis` 核对后，补充并修正：

- Mapper 包装类每次调用使用 `openSession(true)`，自动提交并关闭；跨多条 SQL 的事务必须统一使用同一个手动提交的 `SqlSession` 和 `session.getMapper(...)`。
- 当前 AOT 数据源重建路径只支持 MyBatis `POOLED` DataSource；MyBatis XML 的配置会被解析后重新生成，不能假定所有自定义设置都会原样保留。
- `initial-sql` 在每次应用启动时执行；文档中的 `DROP TABLE` 仅适用于本地演示，不应作为生产环境的启动脚本。
- 修正事务示例中引用了未在前文声明的 Mapper 方法，并为 `@Autowired` 字段补上推荐的 setter。

另发现一项实现问题：`MybatisSerializer` 生成的初始化脚本代码直接使用 `sessionFactory.openSession().getConnection()`，且没有关闭 `Reader`。本次修复改为由 `try-with-resources` 同时管理 `SqlSession` 与 `Reader`，并通过 `SqlSession` 提供的连接执行脚本。MyBatis 3.5.11 的 `ScriptRunner.runScript` 会在执行结束时处理提交 / 回滚，但不会替调用方关闭连接；因此连接仍应由 `SqlSession.close()` 统一释放。

### H1：响应序列化文档与 JsonSerializer 实际路径不完全一致

对照 `JsonSerializer`、`ListSerializer`、`MapSerializer`、`DateSerializer` 和 `ControllerSerializer` 核对后，修正：

- Map 并不是编译期生成遍历代码，而是通过 FastJSON2 的 `JSONObject` 序列化；有泛型的 List 才生成遍历代码，原始 List 会回退。
- Controller 根返回值的直接写出路径主要是 String、byte[]、int 和 boolean；POJO 内的包装类型字段可生成直接写出逻辑，不能笼统说所有包装类型根返回值都直接写出。
- Date / Timestamp 作为 POJO 字段时默认输出毫秒时间戳，可通过 `@JSONField(format=...)` 自定义格式。
- 生成的 POJO 字段会保留 null；成功响应的 message 和失败响应的 data 因此应在示例 JSON 中显示为 null。

深层嵌套示例的分界按当前 `JsonSerializer.serialize(...)` 的递归层级核对，保留原有两组示例；异步响应仍在运行时走 FastJSON2。

### H1：Redisun 客户端未纳入 AOT 销毁流程

对照 `Redisun.close()`、`RedisunSerializer`、`CloudOptionsSerializer` 和 `FeatAnnotationProcessor` 核对后，发现：

- `feat.redis` 配置会在生成的 `loadBean()` 中创建 Redisun 客户端；客户端内部持有多路复用连接池、异步通道组和 BufferPagePool。
- Redisun 提供 `close()` 释放这些资源，但扩展序列化器此前只参与 import 和 Bean 初始化，没有把扩展字段及销毁逻辑写入生成类。
- 因此应用正常关闭时，Redisun 资源没有进入 Feat Cloud 的销毁流程。

本次修复让 `CloudOptionsSerializer` 调用扩展序列化器的 `serializeProperty()` 与 `serializeDestroy()`，由 `RedisunSerializer` 保存客户端实例，并在 `finally` 中调用 `redisun.close()`，确保某个 CloudService 的销毁逻辑抛出异常时，Redisun 仍会释放资源。 同时，`FeatCloud.cloudServer()` 在 `ApplicationContext.start()` 失败时也会调用 `application.destroy()`，清理启动过程中已经创建的资源。

## 已完成事项

- PR #9：Router 指南拆章，已合并。
- Router 路由匹配、拦截器链、Session 和异步处理器文档已按当前源码核对。
- Feat Cloud 的 Bean 注入、方法级 Bean、Controller 请求绑定、Gzip、响应序列化、MyBatis、CloudOptions 与 Profile 行为已对照 AOT 生成器和运行时上下文核对。
- Feat Core / AI 的 Apache 2.0 与 Feat Cloud 的赞助 License 授权口径已在本修复中重新统一。
- `pages/DOCS_GAPS.md` 已登记本轮 Router 文档发现的缺口。

## 尚未验证

- 本轮未执行 `npm ci`。
- 本轮未执行 `npm run build`。
- 当前文档目录在本次分支合并后为 50 篇 MDX 页面；已完成目录清单与结构元数据盘点，已完成 50 篇文档中 Markdown 形式站内链接目标存在性检查，并对 Cloud、Core Router、AI 主线做了源码/API 抽查；其余页面仍需继续逐篇核对。
- 尚未验证构建产物中的 `llms.txt` 是否完整包含新增 Router 章节。

## 后续顺序

1. 在有 npm registry 访问能力的环境中修复并验证 lockfile。
2. 完成全量文档逐篇评审，重点检查 API 与当前源码是否一致、跨页链接是否有效、版本边界是否明确。
3. 根据评审结果逐项更新 `DOCS_GAPS.md`，避免台账保留已经修复的旧问题。



## 2026-11-28：知识架构第一阶段

本轮开始按“认识 Feat → 开始使用 → 构建业务应用 → 理解运行机制 → 扩展能力 → 工程实践 → 技术参考”的阅读过程调整文档入口。

- 重写 `guides/index.mdx`，明确 Core、AI、Cloud 的依赖关系，并给出 Core、Cloud、AI 三条入口路线。
- 新增 `building/index.mdx` 与 `building/first-business-application.mdx`，用任务管理示例串起 Controller、Bean、Service 和 HTTP 请求；示例使用内存存储，明确标注不具备持久化与跨实例同步能力。
- 首页增加“构建第一个业务应用”入口，并移除过时的 v2.4.2 徽标。
- 本轮曾错误地将 Feat Cloud 描述为 Apache 2.0，并把赞助改成可选支持；该表述现已在本修复中撤销，恢复 Cloud 通过赞助获取 License 的规则。
- 更新 Starlight 侧边栏、LLM 文档集合和 `pages/README.md`，纳入新的 `building/` 章节。

**验证状态：**本轮没有可用的本地 npm 安装与构建环境，尚未执行 `npm ci`、`npm run build`，也没有把构建标记为通过。需要依赖仓库 CI 对 Astro 页面、导航、Mermaid 和 `llms.txt` 生成进行验证。


## 2026-11-28：知识架构第二阶段启动

本轮重新读取 master 上的文档树，确认当前共有 52 篇 MDX 页面。已盘点每篇页面的 frontmatter、章节标题、代码导入和主要站内链接，逐篇内容与源码/API 的核验仍在进行，不能把元数据盘点等同于完整审查。

初步发现：

- astro.config.mjs 的侧边栏仍使用“理解 Feat”，而入口页标题已改为“认识 Feat”，导航术语需要统一。
- cloud/mybatis.mdx 仍是一篇独立的 User CRUD 教程；新建的 building/first-business-application.mdx 已使用 Task CRUD。两篇承担相似的 Controller → Service → 数据访问链路，后续应将 MyBatis 文档改成前一篇任务应用的持久化扩展，避免读者重复学习第二套业务。
- Cloud Controller 同时支持 `/:name` 与 `/{name}` 两种路径参数写法，并会在编译期转换为 Core Router 使用的冒号形式；Core Router 本身只支持 `/:name`。MyBatis 示例中的花括号写法并非错误，但本轮改用冒号形式，以和新业务教程保持一致。
- `chatStream` 在 v2.5.0 中从 `void` 改为 `CompletableFuture<ChatResponse>`。为避免第一篇 Quick Start 被版本差异影响，基础示例改用 `chat(...).get()` 展示完整响应；流式调用及其版本边界留在对话模型章节说明。
- 旧的《Feat 官网文档设计》上传稿记录的是 2.1.1 时期架构，并把 Feat AI 描述为仅增强 HTTP Client 的层次；该描述与当前已经确认的 Core → AI → Cloud 依赖关系不一致，不能作为当前架构文案依据。

本阶段优先处理阅读路径与重复内容，再继续按主题核对示例、API、链接和 PDF 阅读体验。


### 第二阶段本轮处理记录

- 将 `cloud/mybatis.mdx` 从独立的 User CRUD 教程改为前一篇任务管理应用的持久化扩展：沿用 `Task`、`TaskController` 和现有 HTTP 接口，只新增 MyBatis 配置、Mapper，并替换 Service 的存储实现。
- 修正 MyBatis 示例中的 shell 路径占位符，避免将尖括号占位符放进可直接复制执行的命令。
- 将 AI Quick Start 的两个示例统一为 `chat(...).get()`，让命令行程序等待完整响应；把流式 API 的版本差异留在对话模型章节，避免 Quick Start 依赖 v2.5.0 才提供的 `chatStream` Future 返回值。
- 将侧边栏“理解 Feat”统一为“认识 Feat”，并修正 `DOCS_GAPS.md` 中错误的 Cloud 授权描述。
- 对 52 篇 MDX 页面中的 Markdown 形式站内 `/feat/...` 链接做了路径存在性检查，未发现失效目标。该检查不覆盖 JSX `href`、图片导入、锚点、代码示例编译和 Astro 构建。

**仍未验证：**本轮未执行 `npm ci`、`npm run build`，也未逐段编译全部代码示例。MyBatis 文档中的配置与 API 说明已结合当前文档记录和仓库 Demo 交叉核对，但仍需 CI 和真实示例项目验证。


## 2026-11-28：Core Router 请求生命周期复核

本轮重新读取 master 中的 `Router`、`NodePath`、`RouterHandlerImpl`、`Chain` 和 `RouterHandler`，并与上传的 Router 源码摘录对照。确认了一个需要写进文档的协议差异：

- HTTP/1.x 在 `Router.onHeaderComplete(HttpEndpoint)` 中按 URI 调用 `matchHandler`，并将选出的处理器设置到当前 `HttpEndpoint`；后续处理沿用该 Handler。
- HTTP/2 在 `Router.handle(HttpRequest, CompletableFuture)` 中按当前请求 URI 调用 `matchHandler`，再调用匹配到的 Handler。
- 当前 master 的 `Router.onHeaderComplete` 不包含向 `uriByteTree` 注册 URI 的逻辑。上传源码摘录中的该行不能直接当作当前 master 的实现依据。
- URI 路径匹配与 HTTP 方法选择是两个阶段：先由 `NodePath` 找到路径处理器，再由 `RouterHandlerImpl#getRouterUnit` 选择方法处理器；方法不匹配时回退到 Router 默认处理器。
- 已将协议请求阶段、处理器选择入口和源码阅读顺序补入 `server/router-matching.mdx`。未修改 Router 运行时代码。

本轮继续确认此前关于模式重叠、拦截器短路、异步推进限制和 Session 惰性创建的文档表述与当前源码一致。当前上传源码摘录与 master 在 `uriByteTree` 细节上存在版本差异，后续以仓库 master 为准。

**验证状态：**本轮只做源码与 Markdown 内容核对，未执行 `npm ci`、`npm run build` 或 Router 集成测试。Astro 构建及文档示例编译状态仍未验证。


## 2026-11-28：HTTPS 与 SSE 示例复核

本轮对照 Feat Core 的 `HttpRequest` / `HttpProtocol`，以及 Feat 当前依赖的 smart-socket 2.2.0 对应 API，检查 HTTPS 与协议升级示例，发现并修正：

- `HttpRequest#getProtocol()` 返回 `HttpProtocol` 对象，不是 `String`。读取可展示的协议名称应调用 `getProtocol().getProtocol()`；修正 HTTPS 示例中的类型错误和 HTTP/2 示例输出。
- smart-socket 的 `ClientAuth` 选项为 `NONE`、`OPTIONAL`、`REQUIRE`，不存在 `REQUEST`；更新说明。
- `PemServerSSLContextFactory` 实现的是 `SSLContextFactory`，不是 `ServerSSLContextFactory`；当前 `SslPlugin` 没有文档原先展示的按域名 Lambda 构造方式。删除不可用的多证书示例，明确 SNI 多证书需要自定义 JSSE `SSLContext` / `KeyManager`。
- mTLS 示例原先既未设置 `SSL_ENGINE_THREAD_LOCAL`，也将 `ClientAuth.REQUIRE` 与 PEM factory 组合成不匹配的构造调用。改为使用 `SslPlugin(SSLContextFactory, Consumer<SSLEngine>)`，在回调中启用 `setNeedClientAuth(true)` 并关联当前请求的 `SSLEngine`；证书读取改用标准 `java.security.cert` API。
- SSE 定时推送示例原先调用 `complete()` 后没有停止 `scheduleAtFixedRate`，会在连接关闭后继续运行。示例现在在正常结束和发送异常时分别关闭调度器，并补充生产环境应管理调度器生命周期的说明。

本轮只修改文档示例和评审记录，没有修改 Feat 或 smart-socket 运行时代码。

**验证状态：**已对照 Feat master 与 smart-socket 2.2.0 API 源码；未执行 Maven 示例编译、`npm ci` 或 `npm run build`。示例的实际编译与 Astro 构建仍待 CI / 本地环境验证。


## 2026-11-28：Core 客户端 API 与生命周期复核

本轮对照 Feat Core 的 `HttpClient`、`HttpRest`、`HttpRestImpl`、`HttpOptions`、`SseClient`、`SseEvent`、`WebSocketClient`、`WebSocketOptions`、`WebSocketListener` 与 `Feat` 工厂方法，复核客户端章节，发现并修正：

- HTTP 客户端采用 `MultiplexClient` 复用连接，不能在客户端总览中概括为每次请求都建立短连接。
- `HttpRest#onClose` 当前通过 `CompletableFuture.thenRun` 注册，只在 Future 正常完成时触发；异常完成走 `onFailure`，不会触发 `onClose`。HTTP 4xx/5xx 是正常收到的 HTTP 响应，应用应检查状态码。
- `onSSE()` 与 `onResponseHeader()` 使用同一个响应头回调槽位，后注册的会覆盖先注册的；识别为 SSE 后会切换事件解析，`onResponseBody()` 不再接收原始数据块。
- `SseEvent` 是类而不是接口，除 ID / type / data 外还提供 retry 与 comment 读取方法；事件 ID 不会自动实现游标保存或断线续传，`Last-Event-ID` 需要应用自行维护。
- SSE 文档中的自动关闭示例原先引用未完成赋值的局部变量，改用 `AtomicReference`；定时关闭与服务端定时推送示例均补上调度器清理，避免遗留线程。
- `WebSocketOptions` 当前没有 `readTimeout`、`writeBufferSize`、`maxFrameSize`；`WebSocketClient` 没有 `header()`、`isConnected()` 或 `close(code, reason)`。请求头应通过 `options().addHeader(...)` 配置，关闭使用无参 `close()`。
- `WebSocketListener#onError` 的签名包含 `WebSocketResponse` 参数；握手非 101 的处理和底层连接异常不是同一回调路径，不能承诺 `onClose` / `onError` 一定覆盖所有网络故障。
- 修正 WebSocket 示例中的 `getStatusCode()` 为 `statusCode()`，并补齐示例导入与应用侧连接状态管理。

本轮只修改客户端文档与评审台账，没有修改运行时代码。

**验证状态：**已对照当前 master API 源码；未执行 Maven 示例编译、`npm ci` 或 `npm run build`。客户端代码示例与 Astro 构建仍待实际编译验证。


## 2026-11-28：Feat AI 学习路径与记忆机制复核

本轮对照 Feat AI 的 `ChatModel`、`Provider`、`ChatResponse`、`ReActAgent`、`AgentOptions`、`MemoryOptions`、`InMemoryMemory`、`VectorMemory`、`EmbeddingModel` 与相关文档，复核 AI 学习路径并修正：

- Quick Start 原先声明支持本地 Ollama / 云端模型两种方式，但 Tabs 只有 Ollama 一个选项；补齐 Gitee AI 云端模型示例，并说明本地 Ollama 不需要云端 API Key。
- 非流式 `ChatModel.chat(...)` 遇到非 200 HTTP 响应时会返回 `success=false` 的 `ChatResponse`，不是 Future 异常完成；流式调用对未建立有效 SSE 的 HTTP 错误会触发 `onError` 并使 Future 异常完成。已按两种路径分别说明。
- Agent 最小示例删除 `getState()` 输出：当前 `ReActAgent` 只更新 RUNNING / TOOL_EXECUTION，没有在完成或失败时写入 FINISHED / ERROR，状态值不能作为终态依据。
- Agent 文档补充 `maxIterations` 的用途，并链接到自定义 `AgentTool` 实现示例。
- Memory 示例将 Agent 检索数量配置改为 `AgentOptions.memoryTopK`；说明 `MemoryOptions.defaultTopK` 只作用于直接调用 `Memory.search(query)`。
- `Memory.clear()` 清除全部会话；当前会话应调用 `clear(sessionId)`。已修正直接 Memory API 示例。
- 当前 `InMemoryMemory` 虽按 sessionId 分桶存储，但 `search()` / `getRecent()` 会遍历所有会话桶，未应用 `sessionIsolation` 过滤。文档已明确警告，不应将其当作多用户隔离边界。
- `VectorMemory` 默认启用 sessionIsolation，但配置中的 sessionId 默认为 null；写入时会为缺失的消息 sessionId 填充默认值，检索则按配置 sessionId 过滤。文档示例现在显式设置 Agent sessionId。
- `VectorMemory.clear()` 当前只清理本地缓存，没有删除持久化 VectorStore 中的数据；`clear(sessionId)` 才会尝试删除指定会话的数据。此行为与 Memory 接口的“清除所有记忆”描述不一致，列为待代码修复项。
- `EmbeddingModel.embed()` 当前是同步阻塞调用，文档补充线程使用提醒。

**仍需单独处理的运行时代码问题：**

1. InMemoryMemory 的会话检索隔离没有真正生效，存在跨 session 记忆串读风险。
2. VectorMemory 的默认 sessionId 与写入时默认 session 标识不一致，未显式配置时可能写入后无法按预期检索。
3. VectorMemory.clear() 未清理持久化 VectorStore。
4. EmbeddingModel 请求体硬编码 `dimensions=1`，而 VectorMemoryOptions 默认 `vectorDimension=1024`；需要结合目标 Provider 实际返回维度验证并修正。
5. ReActAgent 未更新 FINISHED / ERROR 终态。

本轮只修改文档与评审台账，没有修改 Feat AI 运行时代码。

**验证状态：**已对照当前 master 源码；未执行 AI 示例 Maven 编译、`npm ci` 或 `npm run build`。向量记忆示例在上述运行时问题修复前不应被当作已验证的生产配置。

## 2026-11-28：Core 服务端文档第二轮复核

本轮重新读取 Core 服务端文档与 master 源码，重点检查 Router、异步处理、ServerOptions、HTTPS 和协议升级章节之间的衔接，并完成以下调整：

- `server/router-matching.mdx`：补充模式分支由 `HashMap` 保存、遍历顺序不构成 API 契约的说明；进一步明确终端路径参数与通配符叶子共用内部特殊键，不能将 `/users/:id` 和 `/users/*` 当作两个可独立竞争的候选路由注册。补充多个后缀模式重叠时也不应依赖隐含顺序。
- `server/async.mdx`：将“主线程”改为更准确的当前请求处理线程；删除“超过 10ms 就应异步”的固定阈值，改为按阻塞性质、线程隔离和异步编排成本判断。异步示例补充线程池拒绝任务时的 503 响应与 Future 完成处理。
- `server/serveroptions.mdx`：修正 `headerLimiter` 超限行为。当前解析器达到上限后会忽略后续 Header 字段并继续解析请求，不会仅因数量超限返回 400；同步修正参数表述。
- `server/index.mdx`：在 Router 与异步章节之后增加 HTTPS 和协议升级的阅读入口，形成从请求处理到传输能力的连续路径。
- `server/https.mdx` 与 `server/upgrade.mdx`：调整侧边栏顺序，避免与 Router Session、拦截器章节出现重复排序值。
- 清理 async、ServerOptions、HTTPS 页面未使用的 Starlight 组件导入。

源码核对范围包括 `Router`、`NodePath`、`RouterHandlerImpl`、`Chain`、`RouterHandler`、`Context`、`HttpHandler`、`HttpMessageProcessor`、`HttpRequestProtocol`、`ServerOptions`、`HttpServer`、`SessionManager` 与 `LocalSessionManager`。本轮未修改运行时代码。

**验证状态：**已重新读取本轮修改后的 9 篇服务端页面；Markdown 代码围栏数量均为偶数，检查到的 Markdown 站内链接均指向已存在的章节。未执行 `npm ci`、`npm run build` 或 Maven 示例编译；因此 Astro 构建、示例编译和运行行为仍未验证。

## 2026-11-28：安全与静态资源示例复核

本轮对照 `HttpHandler`、`HttpRequest`、`Context`、`WafOptions`、`WAF`、`HttpRequestProtocol`、`BasicAuthServerHandler` 和 `HttpStaticResourceHandler`，修正：

- WAF 示例的 `HttpHandler` lambda 参数是 `HttpRequest`，应通过 `request.getResponse()` 写响应，不能使用 `Context.Response` 字段。
- BasicAuth 示例中的 Router 回调参数是 `Context`，当前 `Context` 没有 `write(...)` 便捷方法，应使用 `ctx.Response.write(...)`。
- WAF URI 检查对根路径 `/` 有显式放行分支；文档补充该边界，避免把白名单描述成对所有路径一视同仁。
- `HttpStaticResourceHandler` 会先 URL 解码，再检查 `../` / `..\`，编码后的穿越片段也会被检查；文档补充这一执行顺序。
- `HttpStaticResourceHandler.handle(HttpRequest)` 同步入口直接抛出 `UnsupportedOperationException`，实际静态资源处理由异步入口完成；文档增加自定义包装时必须转发异步入口的提醒。

未发现 WAF 在报文解析阶段校验、BasicAuth 转发异步 Handler、静态资源 404 / Last-Modified 处理等表述与当前源码存在冲突。

本轮只修改文档示例与说明，没有修改运行时代码。

**验证状态：**已对照当前 master 源码；未执行安全集成测试、静态资源测试、`npm ci` 或 `npm run build`。


## 2026-11-28：工程实践示例与配置边界复核

继续检查日志、部署、测试、性能与 FAQ 页面：

- `HttpServer.httpHandler` 的参数类型是 `HttpRequest`，不是 Router 的 `Context`。修正日志、部署和测试示例中调用不存在的 `ctx.write(...)`。
- `ServerOptions.getByteCache()` 与 `getHeaderNameByteTree()` 是不同缓存树。HTTP 头名称解析实际使用 `getHeaderNameByteTree()`，修正性能调优页自定义 Header 预热示例，避免把 Header 名称加进通用值缓存树。
- `proxyProtocolSupport()` 安装的是 PROXY protocol 插件，不解析 `X-Forwarded-For`。FAQ 补充普通 Nginx HTTP `proxy_pass` 默认不会发送 PROXY protocol 的区别，并提示只有信任的前置代理写入的转发头才可用于识别客户端 IP。
- 先前安全 / 静态资源复核的修正也已保留：WAF 示例使用 HttpRequest，BasicAuth 路由使用 Context.Response；WAF 根路径例外与静态资源异步处理入口均已说明。

日志门面、动态日志级别、HttpServer shutdownHook 顺序、真实端口集成测试策略及主要 ServerOptions 默认值，本轮抽查未发现与当前源码不一致的结论。

本轮只修改文档示例与说明，没有修改运行时代码。

**验证状态：**已对照当前 master 源码并做文本级检查；未执行 JUnit、静态资源安全测试、`npm ci` 或 `npm run build`。

## 2026-11-28：工程实践文档第二轮复核

在 master 已有的安全、静态资源与示例修正基础上，本轮继续对照 Core 源码检查实践文档的语义边界，并补充以下调整：

- `practices/security.mdx`：将 Session 安全入口指向 Core Router Session，明确 Core 默认 `LocalSessionManager` 与 Cloud Redis Session 的边界；补充静态资源处理器的字符串路径检查不等于最终规范化路径及符号链接隔离。
- `practices/static-files.mdx`：修正文件目录与 classpath 模式的无扩展名资源回退差异；明确 `autoIndex` 当前只在文件目录分支提供目录列表；补充符号链接越界不受当前字符串检查保护的限制。保留 master 已有的异步 Handler 入口说明。
- `practices/logging.mdx`：根据 `RunLogger.log()` 的实际判断顺序，说明日志级别刷新不是独立后台轮询，而是在日志调用通过当前级别过滤后才检查系统属性。
- `practices/deploy-core.mdx`：纠正 `shutdownHook` 语义。回调不会接收请求上下文；当前 `HttpServer.shutdown()` 先执行回调，再关闭底层服务，因此它不是停止接收新请求并排空在途请求的完整优雅停机机制。
- `practices/testing.mdx`：补充 Cloud 集成测试片段中缺失的端口就绪等待辅助方法。
- `practices/from-spring.mdx`：修正 `@Param` 仅绑定查询参数的表述，说明其按 Content-Type 从查询参数、表单参数或 JSON 对象取值。
- `practices/faq.mdx`：澄清 Core Router 与 Cloud Controller 是不同层次的 API；移除“外部调用和数据库访问必须异步”的绝对化建议；同步静态资源安全边界，并保留 master 已有的 PROXY protocol 与 `X-Forwarded-For` 区分。
- `practices/performance.mdx`：删除固定的 1ms / 10ms 异步判断阈值；进一步区分 `byteCache`、`headerNameByteTree` 与 `uriByteTree`，明确当前 Core Router 使用 `NodePath`，不会自动注册到 URI 映射树；补充 classpath 静态资源当前无条件设置 gzip 响应头的实现细节。

源码核对范围包括 `BasicAuthServerHandler`、`WafOptions`、`WAF`、`HttpStaticResourceHandler`、`FileServerOptions`、`RunLogger`、`LoggerFactory`、`HttpServer`、`ServerOptions`、`HttpHandler` 和 `HttpRequestProtocol`。本轮只修改文档，没有改动运行时代码。

### 发现的实现层后续事项

1. 已在后续实现修复中处理：classpath 分支按请求的 `Accept-Encoding` 选择 gzip 或原始响应，并设置 `Vary: Accept-Encoding`；显式 `gzip;q=0` 会禁用 gzip，404 响应不会错误携带 `Content-Encoding: gzip`。
2. 已在后续实现修复中处理：文件目录模式会对目标执行 canonical-path 解析，并确认结果仍位于配置的 `baseDir` 下，阻止通过符号链接访问目录外文件。

**验证状态：**已重新读取本轮修改的 8 篇实践页面并检查 Markdown 代码围栏闭合；已修正已知的 `HttpHandler` 示例类型错误。未执行 `npm ci`、`npm run build` 或 Maven 示例编译，不能将 Astro 构建或示例编译标记为通过。
## 2026-11-28：静态资源安全与内容协商实现修复

针对上一轮文档复核发现的两个实现问题，本轮修改 `HttpStaticResourceHandler` 并补充集成测试：

- classpath 资源不再无条件 gzip。处理器读取所有 `Accept-Encoding` 值，识别 `gzip`、`identity`、通配符与 `q` 权重，优先选择权重较高的表示；显式 `gzip;q=0` 优先于通配符。若 gzip 与 identity 都不可接受则返回 406。
- classpath 响应增加 `Vary: Accept-Encoding`，避免共享缓存把 gzip 表示错误复用给不接受 gzip 的客户端。HEAD 与 304 响应保留对应的表示元数据；同时修正客户端 `InflaterStream`，让带有压缩表示头但没有响应体的 HEAD / 304 / 204 等响应正常完成，不会尝试解压空字节流。404 不再带上未实际压缩的 `Content-Encoding: gzip`。
- 文件目录模式在路径片段检查后，对目标执行 `getCanonicalFile()`，并通过 `Path.startsWith(baseDir)` 确认目标仍在资源根目录下，阻止符号链接越界。
- 新增 classpath 测试资源与集成测试，覆盖未发送 Accept-Encoding、identity、gzip、gzip 权重低于 identity、`gzip;q=0` 加 wildcard、identity 被拒绝、所有编码均被拒绝时的 406、HEAD、304 与 404 响应头；新增符号链接越界测试，环境不支持符号链接时由 JUnit Assume 跳过。

本轮改动涉及 `feat-core/src/main/java/tech/smartboot/feat/core/server/handler/HttpStaticResourceHandler.java` 与 `feat-test` 下的静态资源测试和测试资源，并同步修正文档中已经过时的 gzip / 路径安全说明。

**验证状态：**GitHub Actions 在 commit `18c6e6e` 上完成定向测试：两个 `HttpStaticResourceHandlerTest` 类共 6 项测试，0 failures、0 errors、0 skipped。Core 编译、Feat Static 构建和 Redis Session Demo 构建均成功。Windows、macOS、Ubuntu 三个平台的 Native 构建均成功；性能基准任务在合并时仍在执行，Astro 构建未执行。

## 2026-11-29：Feat AI 学习路径与 Agent Harness 文档复核

本轮对照 master 当前源码、Feat AI 文档和 v2.5.0（孵化中）版本记录，调整 AI 文档的知识路径，并补充 Agent Harness 说明：

- ai/index.mdx：去掉 Quick Start 中的 Starlight Tabs，改为适合连续阅读和 PDF 导出的本地 Ollama / 云端模型两种普通章节；按 Chat、Embedding、Agent、Memory、MCP 组织稳定学习入口，孵化能力单独标注。
- ai/chat.mdx：补充 ChatStreamListener.onChunk(ChatChunk) 结构化数据块回调，说明流式 Future 的取消行为，并明确取消后不会继续触发回调。
- ai/agent.mdx：明确 FeatAI.agent(...) 对应 FeatAgent 的 ReAct 使用方式，并将它与 Agent Harness 的独立装配模型区分。
- 新增 appendix/agent-harness.mdx：按执行流程介绍 AgentLoop、ToolRuntime、ToolSpec、ToolPolicy、ApprovalGate、ContextEngine、SessionStore 与 Verifier；补充最小示例、预算、终态、审批、取消和恢复边界。
- ai/jina-ai-tool.mdx：说明现有示例使用 FeatAgent；若接入 Agent Harness，需要额外注册 ToolSpec 与 ToolRuntime。

源码核对得到的关键边界：

- Agent Harness 当前列入 v2.5.0 孵化范围，不应写成所有已发布版本均可用。
- HarnessOptions 默认使用 InMemorySessionStore；当前仓库没有 JsonlSessionStore 实现，进程重启后默认事件轨迹会丢失。
- AgentHarness.resumeAsync(...) 目前是 best-effort 重建，原生 tool_calls 的完整配对关系尚不能无损恢复。
- cancel(sessionId) 在下一步边界生效；SimpleToolRuntime 的超时不会强制终止工具内部线程。
- NativeToolCallLoop 当前每轮只消费第一个 tool_call。
- Harness 预算在 step 边界检查；maxMillis 不会强制中断进行中的模型或工具调用。Token 预算使用模型响应携带的 Usage，Provider 未返回用量时该步按 0 计入。
- HarnessResult.isResumable() 仅对 MAX_STEPS、BUDGET_EXCEEDED、CANCELLED、DENIED 返回 true；UNVERIFIED 和 ERROR 不可续跑。
- ToolSpec 默认 Effect 是 READ；写操作和命令执行必须显式声明副作用等级，不能依赖默认注册行为。
- 默认 ApprovalGate.DENY_ALL；默认 Verifier.NONE 不执行外部机械验收。
- ChatStreamListener 当前包含 onChunk(ChatChunk)，旧文档只介绍了文本、推理、完成和错误回调。
- EmbeddingModel.embed(...) 请求体当前固定写入 dimensions=1。这属于运行时实现风险，不能通过文档文字消除；需要另行检查 Provider 兼容性、返回向量维度及 VectorStore 配置。

本轮仅修改文档，没有修改运行时代码。验证状态：已逐项对照相关 Java 源码与版本记录。GitHub Actions 文档 workflow #457 在 PR #48 的合并预览提交上通过 Astro 构建；首次构建发现 chat.mdx 的泛型尖括号被 MDX 解析为 JSX，改为 HTML 实体后重跑通过。Maven 示例编译尚未执行。


### MCP Client 补充复核

- 新增 ai/mcp-tools.mdx：区分 MCP Client（Feat AI 连接外部 MCP Server）与 MCP Server（Feat Cloud 对外暴露业务能力）；对照 McpClient、McpTool 和 McpProtocol 源码补充初始化、工具注册、分页、多模态结果降级与协议版本边界。
- MCP 侧的实现边界：McpTool.register(...) 只读取工具列表第一页；图片、音频和资源链接结果目前会转成占位文本；当前客户端支持 MCP 2025-11-25 与 2025-06-18，尚未支持 2026-07-28。
- .github/workflows/pages.yml：增加 pull_request 触发，限定 pages/** 变更；PR 只执行构建，不执行 GitHub Pages 部署。

## 2026-11-29：Feat Cloud 企业采用路径与授权口径复核

本轮将评审重点转向 Feat Cloud 的企业采用路径，重新读取 Cloud 首页、业务教程、Spring Boot 迁移、Controller、Bean、编译期工作模型、配置、Session、MyBatis、部署、赞助页，以及相关源码和仓库级说明。

发现并处理：

- `guides/index.mdx` 曾重新出现“Feat 各模块均采用 Apache 2.0、赞助不是 Cloud 使用前置条件”的错误表述。该内容与项目授权约定冲突，本轮已恢复 Core / AI 与 Cloud 的模块授权区分。
- 仓库级 `AGENTS.md` 原先要求 AI 编程助手不得写“Feat Cloud 需要赞助授权”，与赞助页和项目约定冲突。本轮已修正为：Core / AI 使用 Apache 2.0；Cloud 通过项目赞助获取 Feat Cloud License。并明确 `LicenseLoader` 当前缺少 License 时仍可能生成代码属于实现校验问题，不改变授权约定。
- 中英文 README 原先使用全项目 Apache 2.0 徽章和统一许可证描述，容易让企业误以为 Cloud 也采用 Apache 2.0。本轮已将徽章限定为 Core / AI，并在许可证章节明确 Cloud 赞助 License。
- Cloud 快速开始页原先主要是 Hello World 教程入口，缺少企业在阅读代码前需要的产品定位、适用场景和选型边界。本轮增加 Cloud 的业务开发定位、编译期装配、非 Servlet 运行模型、模块依赖、适用场景与明确授权说明；保留原有最小应用教程。
- Spring Boot 迁移页原先用 Starlight Tabs 展示一组对照代码。本轮改为连续 Markdown 章节，改善 PDF 阅读；同时补充字段注入按 Bean 名称匹配及 setter 建议，并收敛“零反射”表述，避免将编译期路由和常规装配的特性夸大为全框架绝对无反射。
- MyBatis 教程原先标题使用“持久化”，但示例连接串是 H2 内存数据库，进程退出后数据会丢失。本轮将示例切换为 H2 文件数据库，数据落在工作目录的 `feat-demo.mv.db`，并说明该方式只用于本地学习，不代表生产数据库的高可用和运维方案。
- `guides/index.mdx` 的阅读路径调整为 Cloud 优先，Core 与 AI 作为按需深入的底层和扩展能力；删除重复的 AI 入口。

本轮未修改 Feat 运行时代码。源码核对范围包括 `RequestMapping`、`Controller`、`CloudOptions`、`FeatCloud`、`LicenseLoader` 与相关 Cloud 文档。

**验证状态：**已检查修改页面的文档结构、关键授权词句和内部链接目标；尚未执行 `npm ci`、`npm run build`、MyBatis 教程 Maven 编译或端到端重启验证。需要通过 PR 文档构建工作流验证 Astro / MDX 构建；H2 文件数据库行为仍需在实际示例工程中运行验证。


## 2026-11-29：官网首页与 Cloud-first 阅读路径

本轮基于当前 master 重新核对首页组件、性能报告、Starlight 侧边栏、LLM 文档集合和 Feat Plus README，并在独立分支调整：

- 首页首屏改为 Feat Cloud 定位，示例切换为可在快速开始中对应的 Controller / RequestMapping 代码，主入口指向 Cloud 快速开始。
- 移除旧 F/E/A/T 产品口号，以及把全项目描述为 Apache 2.0、百万级 QPS、冷启动低于 100ms 和“超越 Vert.x”等缺少当前首页证据支撑的表述。
- 性能区域改用现有 benchmark.mdx 中 Hello World 与 JSON 响应 RPS 数据，保留测试参数和“轻量接口基准不能代表真实业务性能”的边界说明；旧 performance.svg 启动时间和内存数据不再作为首页证据展示。
- 侧边栏与 LLM 文档集合调整为 Cloud 快速开始、业务教程、Cloud 开发指南、生产实践优先；Core 与 AI 保留为底层能力和按需入口。
- 新增 Feat Plus 进阶案例页，并明确 README 已披露的 H2 内存数据库、进程内令牌、无数据库迁移机制和演示账号限制。该案例用于源码阅读和技术评估，不作为生产就绪模板。

当前文档树原有 54 篇 MDX，本轮新增 1 篇 Feat Plus 案例页，合计 55 篇。此前记录的 52 篇属于 2026-11-28 当时的历史盘点数字，不应覆盖为当前统计。

**尚未验证：**本轮修改通过 GitHub 文件 API 写入分支，尚未执行本地 npm ci 或 Astro 构建。需要通过 PR CI 验证 Astro / Starlight 配置、页面编译、侧边栏和 llms.txt 生成；如 CI 不覆盖全部页面链接，还需另行检查。


## 2026-11-29：AI 辅助 Feat Cloud 开发入口

本轮将“开发者可读”与“AI 编程助手可用”作为同一套教材的目标，不另建一份脱离正文的 API 知识库。

- 新增 `building/ai-coding-guide.mdx`：说明 AI 如何读取官方 `llms.txt` / `llms-full.txt`、确认项目版本和依赖、遵守 Feat Cloud 与 Spring Boot 的 API 边界，并按计划、编译、检查生成代码、启动和 HTTP 验证的顺序交付。
- 新增静态文件 `pages/public/feat-cloud-AGENTS.md`：供业务项目直接复制为项目根目录的 `AGENTS.md`。它与仓库根目录现有的框架贡献者 `AGENTS.md` 区分，明确业务项目的授权、编码、构建和验证约束。
- 在 Cloud 快速开始与业务应用学习入口加入 AI 编程指南链接。
- 将 AI 编程指南加入 Starlight LLM 自定义知识集合。根目录 `llms.txt` / `llms-full.txt` 继续由 `starlight-llms-txt` 从 MDX 自动生成，不手工维护副本。
- 当前文档树从 PR #50 合并后的 55 篇 MDX 增至 56 篇；可下载的 AGENTS 模板是静态资源，不计入 MDX 页数。

**尚未验证：**本轮尚未执行 Astro 构建。需要通过 GitHub Actions 检查 MDX 编译、静态模板复制、侧边栏生成，以及新增 LLM 自定义集合是否被正确生成。业务模板本身不是可执行项目，不以单独编译作为验证方式。


## 2026-11-29：Feat Cloud 生产架构与企业评估路径

新增 `cloud/production-architecture.mdx`，将现有 Cloud 与工程实践专题串成一条生产评估路径：

- 单实例到多实例的部署顺序，以及 Fat Jar 中必须保留的 `CloudService` ServiceLoader 文件。
- 本地 Session 与 Redis Session 的区别，并明确 Redis Session 不会自动共享应用自建 TokenStore。
- MyBatis 数据源 / 连接数评估与显式事务边界，提醒注入 Mapper 自动提交与手动 SqlSession 不是同一事务。
- `CloudOptions`、`feat.yml`、Profile 和运行时外部值的配置时机差异。
- TLS 终止、可信代理头、PROXY protocol 与 HTTP 转发头的边界。
- 存活与就绪探针的语义；Feat Plus 中的探针是应用示例，不是框架自动端点。
- JUL 控制台日志、`debug(true)` 的生产风险，以及当前文档没有定义内建 Prometheus / OpenTelemetry 开箱即用能力的事实。
- 上线验证清单与企业选型前应确认的授权、数据状态和运维责任。

本页依据现有 `cloud/session.mdx`、`cloud/cache.mdx`、`cloud/options.mdx`、`cloud/deployment.mdx`、`cloud/mybatis.mdx`、`practices/security.mdx`、`practices/logging.mdx`、`practices/testing.mdx` 及 `demo/feat-plus` README / HealthController 核对；没有把 Feat Plus 应用层实现描述成框架默认能力。

当前文档树从 56 篇 MDX 增至 57 篇。新增页面已加入 Cloud 侧栏自动目录与既有 `cloud/**` LLM 知识集合。

**尚未验证：**本轮尚未执行 Astro 构建；需要通过 PR CI 验证 MDX、Mermaid 和链接构建。该页是架构说明与评估清单，不是新的可执行部署样板。


## 2026-11-29：文档减法重构第一批

在独立分支 `docs/book-structure` 上完成两组内容合并：

- 将 `cloud/controller.mdx` 与 `cloud/response.mdx` 合并为 `cloud/http.mdx`，以一次 HTTP 请求的完整过程组织内容：路由声明、参数绑定、响应返回、序列化与运行时能力。
- 将 `server/router.mdx`、`server/router-matching.mdx`、`server/router-interceptors.mdx`、`server/router-session.mdx` 合并为一篇「Router 与请求处理」，按注册、匹配、拦截器、异步与 Session 组织内容。
- 更新已知站内链接及 `AGENTS.md` 中的 Cloud HTTP 文档入口。
- 新合并页面不使用 Starlight Tabs / Aside，避免核心教程依赖交互组件。
- 当前分支文档页数量由 57 篇减少至 53 篇，净减少 4 篇；页面数量只统计 `pages/src/content/docs` 下的 Markdown / MDX 文件。

**尚未验证：**未执行 `npm ci`、`npm run build`，未运行文档链接检查，也未验证生成的 `llms.txt`。本次只完成内容合并和已知链接更新，不能标记为构建通过。


### 本批追加：FAQ 与 Cloud 故障排查合并

- 将 `practices/faq.mdx` 扩展为「常见问题与故障排查」，合并原 `cloud/troubleshooting.mdx` 的开发期、配置、打包、Redis Session 和 Native Image 排查内容。
- 将日志、测试、部署和 AI 辅助开发指南中的故障排查链接统一指向 FAQ。
- 旧页面已从文档目录移除。技术细节保留在 FAQ 的现象说明中，完整机制仍链接到对应专题。
- 页面总数由 53 减少至 52。

**验证状态：**尚未执行 `npm ci`、`npm run build` 和自动站内链接检查。


### 本批追加：运行模型与 AOT 内容合并

- 将 `cloud/runtime.mdx` 扩展为「编译期工作模型与 AOT 机制」，把原 `appendix/aot.mdx` 中与运行生命周期、CloudService 生成和加载重复的说明并入同一篇。
- 合并后保留模块职责、注解处理器、生成服务类、启动阶段、销毁阶段以及 AOT 与 Native Image 的区别。
- 删除独立的 AOT 附录页面，避免读者在两篇内容高度重叠的文章之间切换。
- 页面总数由 52 减少至 51。

**验证状态：**尚未执行 `npm ci`、`npm run build` 和自动站内链接检查。


### 本批追加：自定义 Jina 工具示例并入 Agent 教程

- 将原 `ai/jina-ai-tool.mdx` 的核心示例并入 `ai/agent.mdx`，作为自定义 AgentTool 的完整示例。
- 更新 AI 导读与 MCP 工具章节中的入口链接，删除单独的 Jina 示例页。
- 该示例是具体第三方服务的工具实现，不再独立占据一个主文档页面。
- 页面总数由 51 减少至 50。

**验证状态：**等待本次提交触发的 Astro build；尚未完成浏览器端内容检查。


## 2026-11-29：主线入口与技术参考边界调整

- 将原 `guides/architecture.mdx`（实际内容为 HTTP 解码、ByteTree、WAF、请求体和业务分发管线）移动到 `server/request-pipeline.mdx`，避免把 Core 内部机制误放在“认识 Feat”入门页。
- 将 Cloud、Core Server、Core Client、AI 的模块首页从自动生成侧边栏中隐藏，在“开始使用”与 Core 客户端入口中保留明确入口，消除同一快速开始页面重复出现的问题。
- 将 Agent Harness 移至 `appendix/agent-harness.mdx`，并在标题与 AI 导读中明确其 v2.5.0 孵化状态；它不再出现在 Feat AI 的稳定学习主线上。
- 核对 HTTP Client 与 SSE Client：虽然 HTTP Client 有 SSE 简介，但 SSE 独立页还包含事件 ID、命名事件、连接关闭、重连请求头和完整服务端测试示例，属于独立协议专题，暂不为减少页面数而强行合并。
- 核对 Cloud 部署与生产架构：前者聚焦 Fat Jar、JRE 容器和 Native Image 交付；后者聚焦多实例状态、数据库事务、代理、健康探针与可观测性，问题边界不同，暂时保留为两篇互补指南。

**页面数量：**仍为 50 篇；本批调整以归位和去重导航为主，不增加新页面。

**验证状态：**最新提交的 Astro build 尚在运行；待 CI 完成后再更新最终验证结论。


### 本轮链接与学习路径复核

- 修正 Agent Harness 移入 `appendix/agent-harness.mdx` 后，AI 导读、Agent 教程和 MCP 教程中残留的旧路径。
- 从 AI 主学习路径中移除重复的 Agent Harness 入口，只在“孵化中的能力”部分保留一次入口。
- 将第一个业务应用教程中的旧章节名称“Controller 与请求处理”更新为当前页面名称“HTTP 接口与响应”。
- 这轮发现 Astro 构建成功不等于站内链接均有效；后续验收需要单独执行链接目标存在性检查。


### 本轮追加：主线准确性与站内链接复核

- 修复 Agent Harness 移至 `appendix/agent-harness.mdx` 后，AI 导读、Agent 教程和 MCP 教程残留的旧链接。
- 删除 AI 导读中重复的 Chat / chatStream API 对照内容；完整响应、流式回调、Future 语义和取消行为以 `ai/chat.mdx` 为唯一说明入口。
- 将 AI 导读的章节标题改为“孵化中的能力”，并明确 Agent Harness 当前属于 Feat v2.5.0 孵化范围。
- 更新 AI 编程指南和第一个业务应用教程中的旧页面名称。
- 对当前 50 篇 MDX 中 `/feat/...` 形式的 Markdown 站内链接逐页检查，链接目标均能对应到现存文档页或公开模板文件。该检查验证目标存在，不替代浏览器端锚点、图片和导航交互检查。
- 对照当前 Feat Core Router、Feat Cloud AOT 和 Feat AI 源码抽查了 Router 的 HTTP 方法回退、HTTP/1.x 与 HTTP/2 处理器选择时机、拦截器同步推进边界，以及 `@Autowired` setter / 反射回退、`@Value` setter 要求和 AgentTool API。
- 未发现需要在本轮继续合并的独立专题；当前阶段以修正事实和入口为主，不为减少页面数量强行合并。

**验证状态：**提交 `45fa9a3` 的 GitHub Actions Astro build 已通过。尚未完成浏览器端人工检查，也未检查最终部署产物中的 `llms.txt` / `llms-full.txt`。


### 本轮追加：PDF 阅读体验检查

- 检查构建产物后发现 5 篇文档仍使用 Starlight Tabs：Core Server 快速开始、Core Client 快速开始、HTTP Client 请求体示例、Core 部署方式、静态资源目录。
- 将这些切换内容改为连续的小节，分别保留浏览器与 curl、Maven 与 Gradle、JSON / 表单 / 原始 Body、Fat Jar / 普通 jar + classpath、文件目录 / classpath 的完整内容。
- 目的不是移除所有网页组件，而是避免关键示例因选项未展开而在 PDF 或纯文本阅读中缺失。
- 5 篇页面已确认不再包含 `Tabs` / `TabItem`；最新构建产物中也不再出现 `starlight-tabs` 或 `role=tablist`。


- 最新提交 `1ff43bf` 的 GitHub Actions Astro build 已通过。
- 对应构建产物包含 50 个文档页面；全部站内路由、锚点和静态模板链接检查通过，未发现失效目标。
- `llms.txt`、`llms-small.txt`、`llms-full.txt` 及其索引目标均已生成；已合并/迁移页面的旧路径未残留，Agent Harness 出现在技术参考索引中。
- Cloud、Server、Client、AI 四个模块首页在侧边栏中各有且仅有一个入口，没有自动目录重复项。

## 2026-12-20：教程入口去重与信息密度优化

- `guides/index.mdx` 收敛为选型入口：按目标选择 Cloud、Core、AI 或 Spring 迁移；保留模块依赖关系、Cloud 运行模型提醒与授权信息，不再重复完整学习路线。
- `building/index.mdx` 收敛为任务导航：用短路径串联快速开始、首个业务应用、MyBatis、专题能力与交付；专题细节统一跳转权威页面。
- 维护原则：入口页回答“去哪看”，教程页回答“怎么完成”，专题页回答“具体能力如何工作”；避免同一概念在多个页面重复解释。
- 本轮为文档结构与内容编辑，尚未执行 Astro 生产构建或逐篇代码运行验证；合并前仍需完成构建、链接和示例核验。
