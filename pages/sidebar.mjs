// Keep page URLs independent of the order in which readers encounter them.
function page(route, label, badge) {
  return { label, link: '/' + route + '/', ...(badge ? { badge } : {}) }
}

export const sidebar = [
  {
    label: '开始使用',
    badge: '开发者',
    items: [
      page('guides', '认识 Feat'),
      page('guides/system-requirements', '系统要求'),
      page('cloud', 'Feat Cloud 快速开始'),
      page('server', 'Core 服务端快速开始'),
      page('client', 'Core 客户端快速开始'),
      page('ai', 'Feat AI 快速开始'),
      page('practices/from-spring', '从 Spring Boot 迁移'),
    ],
  },
  {
    label: '构建业务应用',
    items: [
      page('building', '开发路线图'),
      page('building/first-business-application', '构建第一个业务应用'),
      page('building/task-app', '任务管理应用验收', '人机共用'),
      page('building/ai-coding-guide', '使用 AI 辅助开发', '人机共用'),
    ],
  },
  {
    label: '理解 Feat',
    collapsed: true,
    items: [
      page('architecture/overview', 'Feat 整体架构与设计理念'),
      page('architecture/request', '一次 HTTP 请求的生命周期'),
      page('architecture/threads', '线程模型与异步编程'),
      page('architecture/aot', 'AOT 编译期工作原理'),
      page('architecture/selection', '技术选型与适用边界'),
    ],
  },
  {
    label: 'Feat Cloud',
    collapsed: true,
    items: [
      { label: '基础开发', items: [
        page('cloud/http', 'Controller、参数绑定与响应'),
        page('cloud/bean', 'Bean 与依赖注入'),
        page('cloud/options', '应用配置与环境变量'),
        page('cloud/interceptor', '方法拦截器'),
      ] },
      { label: '数据与状态', items: [
        page('cloud/mybatis', 'MyBatis 数据访问与事务'),
        page('cloud/session', 'Session 与请求状态'),
        page('cloud/cache', '业务缓存'),
      ] },
      { label: '生态集成', items: [
        page('cloud/nacos', 'Nacos'),
        page('cloud/xxljob', 'XXL-Job'),
        page('cloud/mcp', 'MCP 服务'),
      ] },
      { label: '深入理解', items: [
        page('cloud/runtime', 'AOT 与应用生命周期'),
        page('cloud/production-architecture', '生产架构与运维'),
      ] },
    ],
  },
  {
    label: 'Feat Core',
    collapsed: true,
    items: [
      { label: 'HTTP 服务端', items: [
        page('server/serveroptions', 'ServerOptions 配置'),
        page('server/router', 'Router 与路由匹配'),
        page('server/request-pipeline', '请求处理管线'),
        page('server/async', '异步处理'),
        page('server/file-upload', '文件上传'),
        page('practices/static-files', '静态资源服务'),
        page('server/https', 'HTTPS 配置'),
        page('server/upgrade', '协议升级'),
      ] },
      { label: 'HTTP 客户端', items: [
        page('client/http_client', 'HTTP 请求'),
        page('client/sse_client', 'SSE 客户端'),
        page('client/ws_client', 'WebSocket 客户端'),
      ] },
    ],
  },
  {
    label: 'Feat AI',
    collapsed: true,
    items: [
      { label: '模型接入', items: [
        page('ai/chat', '对话模型与流式响应'),
        page('ai/embedding', 'Embedding'),
      ] },
      { label: '智能体开发', items: [
        page('ai/agent', 'Agent 与工具调用'),
        page('ai/memory', 'Agent 记忆'),
        page('ai/mcp-tools', 'MCP 工具接入'),
        page('appendix/agent-harness', 'Agent Harness', '孵化中'),
      ] },
    ],
  },
  {
    label: '工程与生产实践',
    collapsed: true,
    items: [
      page('practices/testing', '自动化测试'),
      page('practices/logging', '日志与可观测性'),
      page('practices/security', '安全实践'),
      page('practices/performance', '性能调优'),
      page('cloud/deployment', 'Feat Cloud 部署'),
      page('practices/deploy-core', 'Feat Core 部署'),
      page('practices/faq', '常见问题与故障排查'),
    ],
  },
  {
    label: '技术参考',
    collapsed: true,
    items: [
      page('reference/annotations', 'Cloud 注解速查'),
      page('reference/configuration', 'Cloud 配置项速查'),
      page('reference/api-limits', 'API 使用限制'),
      page('server/http-constants', 'HTTP 状态码与 Header 常量'),
      page('appendix/benchmark', '性能测试'),
      page('guides/version_history', '版本历史'),
    ],
  },
  {
    label: 'AI 编程资源',
    badge: 'AI 专用',
    collapsed: true,
    items: [
      { label: '专题索引 · llms.txt', link: 'https://smartboot.tech/feat/llms.txt' },
      { label: '全量文档 · llms-full.txt', link: 'https://smartboot.tech/feat/llms-full.txt' },
      { label: '应用约定 · AGENTS.md', link: 'https://smartboot.tech/feat/feat-cloud-AGENTS.md' },
    ],
  },
  {
    label: '社区与支持',
    collapsed: true,
    items: [
      page('sponsors', '赞助与授权'),
      page('appendix/wechat', '公众号文章'),
      { label: 'GitHub', link: 'https://github.com/smartboot/feat' },
    ],
  },
]
