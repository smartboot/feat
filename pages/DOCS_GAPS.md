# 文档缺口台账

用 Feat 写业务时撞到的文档问题，逐条登记、回写后销账。

与 [`DOCS_REVIEW.md`](./DOCS_REVIEW.md) 的分工：那份记录**通读评审进度**（逐步找出过期、矛盾、断链）；这份是**开发过程中实际撞到的缺口**——按代码写不动、写错了才记下来，因为"实际卡住过"比"看起来可以更好"更能说明文档该补什么。

## 使用方式

- **动工前**：先查这张表。如果手上要做的事已在表里，说明文档确实没写清，直接看「结论」列的源码依据，不要重新摸索一遍。
- **收工前**：本次新撞到的缺口追加到表里。补完文档把状态改成 `已回写` 并填 commit。
- 状态：`待回写` / `已回写` / `不补（有意为之）`

## 台账

| # | 主题 | 现象 | 源码依据 | 应补在哪 | 状态 |
|---|---|---|---|---|---|
| 1 | 通用缓存 | 全站 `grep -E "缓存\|cache"` 只命中 ByteTree 字节树、静态资源 `Last-Modified`、拦截器"可用于缓存命中"，**没有业务缓存章节**；读者会以为要自己引 Caffeine/Redis | `feat-cloud/pom.xml` 已依赖 `tech.smartboot:redisun`（optional），`RedisunSerializer` 编译期注册 bean `redisun` | `cloud/cache.mdx`（新增） | 已回写 |
| 2 | Redis 配置键 | `session.mdx`、`troubleshooting.mdx` 写 `feat.redis.host` + `port`，**这两个键无人读取**，配了等于没配 | `RedisunSerializer.serializeLoadBean` 只读 `$.feat.redis.address` / `username` / `password` / `database` | `cloud/session.mdx`、`practices/faq.mdx` | 已回写 |
| 3 | Redis Session 前提 | 文档没说 `store-type: redis` 要求同时存在 `feat.redis` 块 | `CloudOptionsSerializer` L122 判断 store-type，L330 生成 `getBean("redisun")`；而 `redisun` bean 只在 `$.feat.redis != null` 时由 `RedisunSerializer` 注册 → 只配一半能编译通过、启动取不到 bean | `cloud/session.mdx` | 已回写 |
| 4 | 计算属性不输出 | `CacheStats.getHitRate()` 没有对应字段，接口返回里静默少了 `hitRate` | 生成的 `XxxControllerCloudService` 把返回值拼成 JSON 字节，逐字段调 getter；`@PostConstruct` 的返回值不经过运行时序列化 | `cloud/cache.mdx`、`AGENTS.md` | 已回写 |
| 5 | 启动异常被解包 | 启动期 `new IllegalStateException(msg, e)` 的 msg 在控制台看不到，只剩 `Connection refused` | `FeatException(String, Throwable)` 调用 `getRootCause(cause)`，一路解包到最底层 | `cloud/cache.mdx`、`AGENTS.md` | 已回写 |
| 6 | 改 `feat.yml` 后 `mvn compile` 不重新生成 | 只改 yaml 后跑 `mvn compile`，装配代码仍是旧的 `setProvider("memory")`，`clean` 后才变成新值 | Maven 增量构建未触发注解处理器 | `AGENTS.md` 第 12 条、`cloud/cache.mdx` | 已回写 |
| 7 | MyBatis 会话与事务 | `mybatis.mdx` 全文无 `sessionFactory` / `SqlSession` / 事务；末尾只写"后面继续扩展权限、事务、校验时结构不会乱" | `MybatisSerializer` 在 `loadBean` 末尾 `addBean("sessionFactory", ...)`，`@Autowired` 在之后的 `autowired` 阶段，所以可直接注入 | `cloud/mybatis.mdx` 增「会话与事务」一节 | 已回写 |
| 8 | MyBatis 示例教反了 | `demo/mybatis` 的 Service 用 `catch (Exception e) { e.printStackTrace(); return false; }`，正是会让事务失效的写法 | `demo/mybatis/src/main/java/.../service/` | 改示例 + 在 `mybatis.mdx` 点明为什么不 catch | 已回写（示例已去掉 try/catch） |
| 9 | `@Value` 写法 | `bean.mdx` 写 `@Value("app.name")`，`nacos.mdx` / `xxljob.mdx` 写 `@Value("${...}")`，`options.mdx` 说必须带 `${}` | 以 AOT 生成代码为准：不带 `${}` 注入的是字面量 | `cloud/bean.mdx` | 已复核（`cloud/bean.mdx` 已区分字面量与 YAML 路径） |
| 10 | `cloud/runtime.mdx` | 旧记录称整页约一半在讲已删除的 `feat-cloud-aot-vm` 模块；复核当前页面后未发现该旧模块叙述 | 当前 `cloud/runtime.mdx` 已围绕 `feat-cloud-aot`、`feat-cloud-starter`、`CloudService` 与 `ServiceLoader` 展开 | `cloud/runtime.mdx` | 已回写（2026-11-28 复核；见 DOCS_REVIEW H2） |
| 11 | 嵌套层数决定序列化路径 | `response.mdx` 的表格只写「数组、`Object`、嵌套过深对象 → 回退到 FastJSON2」，没说「深一层」的判据，更没说回退后**字段集合会变**。实测 `RestResult → LoginResponse → CurrentUserResponse → List<MenuItem>` 里的元素省略了值为 `null` 的字段，而同样这些元素在 `RestResult → CurrentUserResponse → List<MenuItem>` 里是逐字段写出、包含 `"permission": null` | 生成的 `AuthControllerCloudService`：`/api/auth/login` 用 `os.write(JSON.toJSONBytes(p3))`，`/api/auth/me` 展开成 `p2.getXxx()` | `cloud/http.mdx` 加 caution | 已回写 |
| 12 | Router 异步处理器 Lambda | 旧示例使用 `(context, future) ->` 注册 Router 处理器，但 `RouterHandler` 只有一个抽象方法，双参数重载是默认方法，示例无法编译 | `RouterHandler#handle(Context)` 是唯一抽象方法；异步实现需匿名类重写 `handle(Context, CompletableFuture)` | `server/router.mdx`、`server/async.mdx` | 已回写（`d5dd22e` / `f07bcd8`） |
| 13 | SessionManager 类型 | 旧文档称其为接口，指导用户 implements | `SessionManager` 是抽象类，存储扩展点是 `getSession(String)` 与 `createSession()` | `server/router.mdx` | 已回写（`9781278`） |
| 14 | 拦截器短路与异步推进 | 旧示例手动完成 Future，未说明 Router 在链路中断后会完成 Future；也未说明延迟异步调用 `chain.proceed` 的限制 | `Router#matchHandler` 在 `chain.proceed` 返回后检查 `Chain#isInterrupted` 并完成 Future | `server/router.mdx` | 已回写（`27aabcd`） |
| 15 | 路由匹配优先级 | 旧文档承诺精确 > 参数 > 通配符的全局优先级，无法覆盖重叠模式的实际行为 | `NodePath` 使用 `HashMap` 保存模式节点，比较深度且通配叶子存在提前结束分支；终端参数与通配符使用同一特殊键 | `server/router.mdx` | 已回写（`1309e15`） |
| 16 | Feat Cloud 赞助授权口径 | 曾将 Cloud 与 Core、AI 一并写成 Apache 2.0，并把赞助描述为可选支持；2026-11-29 复核又发现 `guides/index.mdx` 回归了该错误口径 | 项目既有商业约定：Core / AI 为 Apache 2.0；Cloud 通过赞助获取 Feat Cloud License。`LicenseLoader` 当前未配置 License 时仍会生成代码，这是实现校验问题，不改变授权约定 | 首页、Cloud 快速开始、认识 Feat、赞助页、支付弹窗、README、`AGENTS.md`、`llms.txt` | 已回写（2026-11-29；本轮同步修正并增加回归检查） |
| 17 | `setPackages` 语义 | 文档把它称为包扫描范围，容易理解为编译期少生成代码 | `AbstractCloudService.acceptService` 在运行时用生成类名 `startsWith(pkg)` 过滤服务；注解处理器仍会生成服务代码 | `cloud/options.mdx`、`AGENTS.md` | 已回写（2026-11-28；见 DOCS_REVIEW H1） |
| 18 | 配置占位符特殊边界 | 文档泛称 `server.*` 都支持 `${}`，并容易把 `@Value` 的 YAML 路径与外部环境变量解析混为一谈 | `CloudOptionsSerializer` 对 `autoSSL`、Session 特殊键单独读取；`RedisunSerializer` 对 `address` 直接写入；`serializerValueSetter` 先按 YAML 路径取值，再由类型 Serializer 解析值 | `cloud/options.mdx`、`cloud/bean.mdx` | 已回写（2026-11-28；见 DOCS_REVIEW H1） |
| 19 | Controller 请求绑定边界 | 文档只把 `@Param` 描述为查询参数，未说明 JSON / 表单来源；未说明路径参数支持类型和默认转换值 | `ControllerSerializer` 根据 Content-Type 选择 JSON 或 request parameters；`@PathParam` 仅支持 String、int/Integer、long/Long，数值转换默认 0 | `cloud/http.mdx` | 已回写（2026-11-28；见 DOCS_REVIEW H1） |
| 20 | Controller 方法限制与 Gzip | 文档未说明 `RequestMapping.method` 默认不限制 HTTP 方法，也未说明全局 Gzip 配置 | `RequestMapping.method()` 默认空数组；`ControllerSerializer` 读取 `server.gzip` / `server.gzipThreshold` 覆盖控制器配置 | `cloud/http.mdx`、`cloud/options.mdx` | 已回写（2026-11-28；见 DOCS_REVIEW H1） |
| 21 | MyBatis 数据源与配置重建 | 文档未说明 AOT 只支持 POOLED DataSource，且 XML 中自定义配置不一定完整保留 | `MybatisSerializer` 仅对 `PooledDataSource` 生成重建代码，并显式复制有限的 Configuration 属性 | `cloud/mybatis.mdx` | 已回写（2026-11-28；见 DOCS_REVIEW H1） |
| 22 | 响应序列化路径 | 文档把 Map 和所有包装类型都描述为编译期直接写出，遗漏了 Map / 数组 / 原始 List 的 FastJSON2 回退路径 | `MapSerializer` 使用 `JSONObject`；`ListSerializer` 仅对声明泛型的 List 生成遍历；`JsonSerializer` 对数组、Object、深层类型回退 | `cloud/http.mdx` | 已回写（2026-11-28；见 DOCS_REVIEW H1） |
| 23 | RestResult JSON 示例 | 示例省略了生成序列化代码会输出的 null 字段 | `RestResult` 的四个字段均参与 POJO 序列化；生成代码对 null 写出 `null` | `cloud/http.mdx` | 已回写（2026-11-28；见 DOCS_REVIEW H1） |
| 24 | Router 匹配的协议时机 | 原文只描述 URI 到达 Router 后的统一匹配，未区分 HTTP/1.x 与 HTTP/2 的调用入口；上传的旧源码摘录还包含当前 master 已不存在的 `uriByteTree.addNode` | 当前 master 的 `Router.onHeaderComplete` 在 HTTP/1.x 请求头接收完成时匹配并设置 Handler；HTTP/2 在 `Router.handle` 中按 URI 匹配；当前 master 不含该 `uriByteTree` 注册语句 | `server/router.mdx` | 已回写（2026-11-28；本轮复核） |
| 25 | HTTPS API 类型与 TLS 示例 | HTTPS 文档把 `HttpProtocol` 当成 String，ClientAuth 列举了不存在的 `REQUEST`，多证书 Lambda 构造与当前 `SslPlugin` API 不匹配；mTLS 示例缺少请求级 SSLEngine 关联；SSE 定时任务在连接关闭后仍继续调度 | Feat `HttpRequest#getProtocol()` 返回 `HttpProtocol`；smart-socket 2.2.0 的 `ClientAuth` 只有 `NONE/OPTIONAL/REQUIRE`，`SslPlugin` 构造器接收 `SSLContextFactory` 与可选 Consumer；`SseEmitter.complete()` 只关闭连接，不负责取消应用创建的定时任务 | `server/https.mdx`、`server/upgrade.mdx` | 已回写（2026-11-28；本轮复核） |
| 26 | Core 客户端 API 与回调边界 | 客户端文档将可复用的 HTTP 连接描述为短连接；`onClose` 被描述成成功/失败都会触发；SSE 示例把 `SseEvent` 写成接口、自动续传描述不清且存在调度器泄漏；WebSocket 文档调用不存在的配置方法、头设置方法、连接状态方法和 close 重载，并使用错误的 `onError` 签名 | `HttpClient` 使用 `MultiplexClient`；`HttpRestImpl#onClose` 使用 `thenRun`；`SseEvent` 是类；`WebSocketOptions` / `WebSocketClient` / `WebSocketListener` 当前公开 API 与文档调用不一致 | `client/index.mdx`、`client/http_client.mdx`、`client/sse_client.mdx`、`client/ws_client.mdx` | 已回写（2026-11-28；本轮复核） |
| 27 | Agent Memory 会话隔离与清理 | 文档原先宣称默认会话隔离已生效，并将 `Memory.clear()` 描述为清理当前会话；当前实现中 InMemoryMemory 的检索跨所有 session 桶，VectorMemory 默认 sessionId 为空且 clear() 不删除持久化向量数据 | `InMemoryMemory#search/getRecent` 遍历全部 sessionMemories；`VectorMemory#search` 按 options.sessionId 过滤而写入缺失 ID 时填充 default；`VectorMemory#clear` 只清缓存，`clear(sessionId)` 才删除指定会话 | `ai/memory.mdx` | 文档已澄清；运行时代码问题待修复 |
| 28 | Embedding 向量维度 | 文档没有提示 embed 是同步阻塞调用，也没有提醒向量集合维度需匹配模型实际输出 | `EmbeddingModel.embed` 内部等待 HTTP Future；请求体当前硬编码 `dimensions=1`，而 `VectorMemoryOptions` 默认维度为 1024，需验证 Provider 实际行为 | `ai/embedding.mdx`、`ai/memory.mdx` | 文档已补充限制；运行时代码问题待修复 |
| 29 | Agent 状态终态 | Agent 示例打印 `getState()`，容易让开发者把状态值当作任务完成标志 | 当前 `ReActAgent` 只写入 RUNNING / TOOL_EXECUTION，没有写入 FINISHED / ERROR | `ai/agent.mdx` | 已从最小示例移除；运行时代码问题待修复 |
| 30 | 安全与静态资源示例 | WAF 的 HttpHandler 示例错误地使用 Context 字段；BasicAuth Router 示例调用不存在的 Context.write；文档未说明 WAF 根路径放行及静态资源 Handler 的异步入口限制 | HttpHandler 接收 HttpRequest；RouterHandler 接收 Context；WAF.checkUri 对 `/` 直接放行；HttpStaticResourceHandler 同步 handle 直接抛 UnsupportedOperationException，异步入口先 URL 解码再检查穿越片段 | `practices/security.mdx`、`practices/static-files.mdx` | 已回写（2026-11-28；本轮复核） |
| 31 | Core HttpHandler 示例参数类型 | 日志、部署、测试文档把 `HttpHandler` 的 `HttpRequest` 参数当作 Router 的 `Context`，调用不存在的 `write(...)` | `HttpHandler#handle` 接收 `HttpRequest`，应使用 `request.getResponse().write(...)`；RouterHandler 才接收 `Context` | `practices/logging.mdx`、`practices/deploy-core.mdx`、`practices/testing.mdx` | 已回写（2026-11-28；本轮复核） |
| 32 | Header 缓存与 PROXY protocol 边界 | 性能页把自定义 Header 名称加到通用 ByteTree；FAQ 容易让人误以为 `proxyProtocolSupport()` 能读取 X-Forwarded-For | Header 名称解析使用 `getHeaderNameByteTree()`；`proxyProtocolSupport()` 安装 PROXY protocol 插件，不解析 HTTP 转发头 | `practices/performance.mdx`、`practices/faq.mdx` | 已回写（2026-11-28；本轮复核） |
| 33 | HTTP 常量类用法 | AI 按 Spring 习惯写 `setHttpStatus(404)`（Feat 无单参数 `int` 重载，编译不过）、`getHeader("Authorization")`、`"application/json"`；文档原有 12 处 `setHttpStatus(裸数字)` 示例，且没有一处系统讲 `HttpStatus` / `HeaderName` / `HeaderValue` | `HttpResponse` 只有 `setHttpStatus(HttpStatus)` 与 `setHttpStatus(int, String)`；Header 的 set/get 有 `HeaderName` 重载；三个类均在 `tech.smartboot.feat.core.common`，服务端客户端共用 | 新增 `server/http-constants.mdx`；改 `building/ai-coding-guide.mdx`、`practices/from-spring.mdx`、`AGENTS.md`、`server/router.mdx`、`server/async.mdx`、`client/http_client.mdx` | 已回写（2026-12-20） |
| 34 | HTTP 客户端等待结果 | 原示例直接 `submit().get()`，没有等待上限 | `HttpRestImpl.submit()` 的 catch 分支仅打印异常，不能假定发送异常都会立即结束 Future。示例用限时 get，等待超时不会自动取消请求 | `client/index.mdx` | 已回写 `1acfbc7` |
| 35 | PUT 与原始请求体 | `rest()` 返回的接口没有 `postJson`，写正文后再改头也可能抛异常 | `HttpClient.rest` 返回 `HttpRest`，`HttpPost` 提供 `postJson`。`HttpRestImpl.write` 调用 `willSendRequest`，后续设置头会触发 `commitCheck` | `client/http_client.mdx` | 已回写 `da0ebef` |
| 36 | SSE 异步消费 | 回调结束后保留事件对象可能丢失字段 | `SseEvent` 持有原始 Map，`ServerSentEventStream` 在分发后清空它。跨线程前取出字符串 | `client/sse_client.mdx` | 已回写 `0b68a34` |
| 37 | WebSocket 首次发送 | 旧交互示例缺少客户端 WebSocketResponse 导入，且可能在握手完成前发送 | `WebSocketClient.connect` 发出握手，`onHeaderComplete` 收到 101 才调用 onOpen，其他状态进入 onClose | `client/ws_client.mdx` | 已回写 `b8a6844` |
| 38 | Core 配置 | 同一示例两次监听 9090，线程数默认值缺少下限 | `HttpServer.listen` 绑定端口，`ServerOptions.threadNum` 初值取可用处理器数与 2 的较大值。两种启动方式改为互斥示例 | `server/serveroptions.mdx` | 已回写 `09d8b2e` |
| 39 | HTTP/1.x 请求管线 | Router 选择时机在两页不一致，请求限制容易误解为仅计算正文 | `Router.onHeaderComplete` 选处理器，HTTP/2 走 `Router.handle`。`HttpRequestProtocol.decode` 调用 `HttpEndpoint.decodeSize` 扣减剩余额度 | `server/router.mdx`、`server/request-pipeline.mdx` | 已回写 `844b7b8`、`5a4e402` |
| 40 | 异步响应 | 错误分支使用不存在的单整数状态码重载，工作线程内写入异常未处理 | `HttpResponse.setHttpStatus` 接收 HttpStatus 或 int 与 String，`write` 可能抛 IOException。异步异常通过 Future 传递 | `server/async.mdx`、`server/router.mdx` | 已回写 `d891ec9`、`3c60b55` |
| 41 | HTTPS 与协议升级 | 旧示例证书文件名不一致，并误称 HTTPS 自动开启 HTTP/2 | `HttpsPemDemo` 使用输入流，`Http2Upgrade.init` 处理协议前言，`handleHttpRequest` 在 handle 返回后关闭流响应。补充 ALPN、回退验证和异步边界 | `server/https.mdx`、`server/upgrade.mdx` | 已回写 `478beca`、`3f8af3b` |
| 42 | Core 文件上传 | 原 FAQ 没有服务端接收与保存示例，容易误用媒体类型获取 boundary 或混淆文件和请求上限 | `Endpoint.getContentType` 去除参数，`MultipartFormDecoder` 从原始头取 boundary 并累计文件大小，`HttpEndpoint.getParts` 检查正文长度，`PartImpl.write` 移动文件 | `server/file-upload.mdx` | 已回写 `6036b17` |
| 43 | 静态资源和部署 | 旧静态资源示例缺少 main 方法，打包示例未指定下游命令需要的 app.jar 名称 | `HttpStaticResourceHandler` 根据 baseDir 选择资源来源，`HttpServer.shutdown` 先运行回调。补充启动类、Maven finalName 与验证命令 | `practices/static-files.mdx`、`practices/deploy-core.mdx` | 已回写 `9cbec35`、`1792292` |
| 44 | Cloud 配置与 MyBatis | 同一项目同时创建 feat.yml 和 feat.yaml 后，新增的 MyBatis 配置可能未加载 | `FeatAnnotationProcessor.loadYamlConfig` 按顺序找到第一份文件后停止。把配置合并到现有文件，优先 feat.yml | `cloud/options.mdx`、`cloud/mybatis.mdx` | 已回写（同次提交） |
| 45 | 方法拦截器 | 注解绑定示例引用未定义的 TimingInterceptor，且重复绑定的顺序不直观 | `AbstractSerializer.resolveInterceptors` 在每个层级先收集绑定再追加显式列表。示例改用同页 LoggingInterceptor | `cloud/interceptor.mdx` | 已回写（同次提交） |
| 46 | Redis 配置与会话 | 业务缓存和 Session 使用不同的配置入口，单独配置 Redis 不能切换会话后端 | `CacheStoreProvider` 读取 feat-plus.cache，`CloudOptionsSerializer` 根据 server.session.store-type 选择管理器，`RedisunSerializer` 读取 feat.redis，Cloud 的 redisun 依赖为 optional | `cloud/cache.mdx`、`cloud/session.mdx` | 已回写（同次提交） |
| 47 | Cloud 交付 | 启动类所在包与示例产物名称不明确，容器前台运行会阻塞后续验证命令 | 对齐 Bootstrap 包名、Maven finalName 和镜像 COPY，使用后台容器分端口验证。生产探针参照 Feat Plus 的 HealthController | `cloud/deployment.mdx`、`cloud/production-architecture.mdx` | 已回写（同次提交） |
| 48 | 对话与流式终态 | 多轮示例使用了缺失的单参数列表重载，已收片段可能在无结束标记时返回 | `ChatModel.chat(List<Message>, List<Tool>)` 无工具时传 null。流式正常收尾路径可返回 partialResponse，需校验结果 | `ai/chat.mdx` | 已回写（同次提交） |
| 49 | Agent 与 MCP | 模型调用、工具执行和分页发现难以单独验证 | `ReActAgent` 使用 chatStream，`McpTool.register` 只取首页，`McpClient.asyncListTools` 缓存首页。新增独立工具测试和按名分页注册 | `ai/agent.mdx`、`ai/mcp-tools.mdx` | 已回写（同次提交） |
| 50 | Cloud 入门与 MCP 验收 | 快速开始缺少版本属性和包名，MCP 服务缺少独立验证入口 | 统一 Maven 属性和示例包，使用 McpClient 分端点检查工具 | `guides/system-requirements.mdx`、`cloud/index.mdx`、`cloud/mcp.mdx` | 已回写（同次提交） |
| 51 | 向量记忆与检索 | 旧示例使用不存在的 Chroma 构造方法，无法验证召回与删除 | ChromaVectorStore 的 SearchRequest 查询返回空列表，按表达式删除未实现。补充独立存取、维度和跨实例验证 | `ai/embedding.mdx`、`ai/memory.mdx` | 文档已回写，适配器限制仍在 |
| 52 | Nacos 与 XXL-Job | 服务注册与可调用性混淆，示例配置文件名与仓库不一致 | Nacos 3.2.3 显式注销同组实例。对照 demo/xxljob 的 feat.yaml、Compose 回调地址和两个处理器 | `cloud/nacos.mdx`、`cloud/xxljob.mdx` | 已回写 |
| 53 | 测试与日志 | 后台测试线程没有显式停服，日志采集遗漏标准错误流 | FeatCloud.cloudServer 返回 HttpServer，RunLogger 使用 ConsoleHandler，通过当前级别判断后才检查覆盖值 | `practices/testing.mdx`、`practices/logging.mdx` | 已回写 |
| 54 | Spring 迁移与 AI 编程 | 返回包装改变响应结构，状态码和 Header 重载说明不完整 | 对照 RequestMapping、Autowired、HttpResponse、HttpRequest 和 Context，区分签名约束与编码建议 | `practices/from-spring.mdx`、`building/ai-coding-guide.mdx` | 已回写 |
| 55 | AI 入口和跨页示例 | 框架指南重复维护旧版依赖并指向已移动页面，四个快速开始在全量文档同名 | 复用 Cloud 快速开始，按模块区分标题。构建前核对版本、示例和站内链接，构建后校验全量与专题覆盖及应用模板 | `AGENTS.md`、`pages/scripts/check-docs.mjs`、`astro.config.mjs` | 已回写 |
| 56 | 双用户任务实战 | 从快速开始继续开发时同名 Bootstrap 可能覆盖原路由，缺少无 IDE 启动与双用户授权验收 | 仅参考官网，用已发布依赖在 JDK 17 下编译，两个独立 Cookie 容器和 20 次 HTTP 请求覆盖退出、越权与重启 | `building/task-app.mdx`、`examples/task-app`、Cloud 与测试教程 | 已回写 |
| 57 | 业务案例下线 | 旧案例同时出现在首页、教程及 AI 入口 | 移除案例页和专属缓存配置，保留通用事务与缓存实践 | 首页、业务应用、架构、缓存与仓库索引 | 已回写 |
| 58 | 技术速查 | 同名注解、配置初值和重载分散 | 从注解定义、配置读取点和方法声明生成清单，人工维护使用限制 | `reference/` | 已回写 |
| 59 | 版本差异与动态配置 | 正则漏掉复杂重载，旧教程误称裸路径可注入字面量 | 对照 v2.5.0 与 master，AbstractSerializer.serializerValueSetter 拒绝非空裸路径。增加语法树抽取与正式版基线 | 技术参考、Bean、迁移、FAQ 和 AI 约定 | 已回写 |
| 60 | 架构原理 | 难以串联编译期路由、请求完成和事务边界 | v2.5.0 的 FeatCloud、HttpMessageProcessor、ApplicationContext 和 MapperSerializer | `architecture/` 五篇 | 已回写 |
| 61 | 教程阅读量 | 完整代码和历史记录遮挡操作步骤，导航与专题重复 | 保留页面与标题，按任务收敛为七组；校验折叠区所有语言的代码进入全量文本 | `sidebar.mjs`、各教程、`scripts/check-docs.mjs` | 已回写 |
| 62 | 双用户便签盲测 | 两份实现都需自行推断 Session 与多个 JSON 字段绑定、Mapper 参数及失败响应约定 | [Feat 2.5.0 实测](https://github.com/smartboot/feat/actions/runs/51413162608)，两份首版各通过 24 次请求；已登录后再次认证失败的行为需单独约定 | HTTP、Session、MyBatis、测试及 AI 指南与模板 | 已回写 |

## 已确认「不补」的

| 主题 | 结论 |
|---|---|
| Spring 兼容层（`@GetMapping`、`@RestController`、全局异常处理） | 不是缺口。缺这些是设计边界，`AGENTS.md` 的「会写错的地方」已列出替代写法 |

## 附录：一条命令列出编译期消费的全部配置键

改配置相关文档前先跑这个，比翻源码快：

```bash
grep -rnE 'JSONPath\.eval\(config' feat-cloud-aot/src/main/java \
  | sed 's/.*JSONPath.eval(config, //' | sed 's/).*//' | sort -u
```

输出即 `feat.yml` 里真正生效的键。没出现在这里的键，写进 `feat.yml` 不会报错，但也**不会生效**。

## 2026-12-26：HTTP/1.1 教程验收

- `TaskApiTest` 面向普通 HTTP/1.1 服务，显式指定 JDK HttpClient 协议并断言实际响应协议。Feat 2.5.0 对未接受的 h2c Upgrade 请求可能将无请求体误判为未读完的升级流，并在返回 200 后关闭连接；原始 TCP 探针确认该行为。教程仍执行所有成功和失败路径，不增加请求重试、跳过测试或强制短连接。中英文示例及单用户下载包保持同步。
- 底层协议缺陷须独立修复并在新的 Core 版本中回归验证；本文不声称已发布的 2.5.0 已修复。

## OTLP（开发分支）

- Cloud 新增可选 Starter，配置、编译期裁剪、路由级生命周期及异步传播边界已回写中英文 Cloud options；示例使用真实 HTTP 并解析 OTLP protobuf。

- Bean 生命周期及配置边界：生成代码在本应用业务初始化回调前启动 SDK、销毁回调后关闭；区分编译期 enabled 与运行期信号占位符，说明关闭 Profile 不提供 Bean，并注明最终指标尽力刷新。已同步中英文 Cloud options。

- HTTP 指标与部署韧性：区分活动路由请求与 TCP 连接数、直方图计数与采样；说明链路路径字段、指标基数、Collector 故障隔离和导出边界。已回写中英文 Cloud options。

- AsyncResponse 直接复用业务 Future：路由完成时采集、无额外生成桥接对象，不自动恢复跨线程序列化的上下文。已回写中英文 Cloud options 和实际验收示例。

- OTLP 多 AOT 模块：原先每个模块注册并关闭同名 Bean，导致重复注册与生命周期顺序问题。已在中英文 `cloud/options.mdx` 回写应用级共享、信号并集、标准 SDK 关闭和异步终止原因；由独立模块编译及真实 HTTP 测试验证。

- OTLP 生命周期简化：复用 `ApplicationContext.getBean/addBean` 及现有 `loadMethodBean()` 阶段，由首个注册 Bean 的 CloudService 在自身 `destroy()` 中关闭 SDK，无需修改 ApplicationContext；中英文配置文档明确 SDK 从所有模块的依赖注入阶段起可用、早于拥有者的 Bean 工厂方法及晚于拥有者销毁的 `@PreDestroy` 不保证可用，补充工厂方法、依赖注入及销毁阶段失败回滚验证。

- OTLP 插桩位置简化：普通注解路由在 `onHeaderComplete()` 中代理实际匹配的 HttpHandler，不再包装 RouterHandler。中英文 Cloud options 及示例说明 body 阶段拦截器、单一完成代理、Keep-Alive 复用和显式关闭时未完成 Future 的边界。

- OTLP 观测边界收敛：仅在 Handler 执行及 Future 完成时记录，断连不主动终止观测，SDK 销毁阶段收尾未完成异步观测。中英文 Cloud options 和示例明确活跃请求指标的含义、未完成 Future 的保留成本及业务超时/取消责任。

- OTLP 请求头提前结束：鉴权拦截器可在生成路由的头回调之前提交/关闭响应或抛出异常，原 Handler 插桩不会执行。复用 smart-socket Plugin 在 Router 回调前安装代理，同步记录提前结束事件（不创建 Future，不修改 Core/Cloud）；未取得模板时省略 http.route，正常路由保持原插桩及计时边界。中英文 Cloud options 与 OTLP 示例明确应用级拒绝范围及头回调 Context 边界。
