# Feat 文档站点

本目录是 Feat 官方文档站点，基于 [Astro](https://astro.build/) 与 [Starlight](https://starlight.astro.build/) 构建。

正式文档内容位于 `src/content/docs/`，按 Feat 的模块与阅读场景组织。修改教程时，应以仓库当前源码和可运行示例为依据，不要直接沿用 Spring 或其他框架的惯例。

## 本地开发

文档源码解析需要 JDK 21，应用本身的 Java 版本要求不变。另需 Node.js 24（与 GitHub Pages 工作流保持一致）及 npm。

在本目录执行：

```bash
npm install
npm run dev
```

开发服务器启动后，按终端输出的地址访问。

## 技术参考维护

在完整仓库的 pages 目录执行 `npm run reference`。构建会刷新三个速查页的 generated 标记区。方法与配置调用使用 JDK 语法树，只解析源码，不加载框架或运行注解处理器。注解成员和服务端可用类型列表仍按声明模式提取。运行 `node scripts/test-reference.mjs` 验证复杂签名和动态键。

正式版基线保存在 `scripts/release-reference.json`。升级时先更新版本历史，获取对应发布标签，然后在 pages 目录执行以下命令（替换版本号）。必须使用干净的正式版工作树。修改提取规则时也要用同一规则重新生成基线。

```bash
git worktree add --detach ../../feat-release v2.5.0
node scripts/reference.mjs ../../feat-release
npm run reference
npm run check:docs
git worktree remove ../../feat-release
```

核对基线与生成页差异后一起提交。清单比较包含参数名、声明文本与读取位置，不能代替兼容性测试。

## 构建与预览

```bash
npm run check:docs
npm run build
npm run preview
```

- `npm run check:docs` 使用 Node 24 读取仓库中的文档与两份 AGENTS 文件，无需安装依赖。检查标题、站内页面链接、最新正式版与入门依赖、Cloud 示例和测试响应、AI 模型环境变量以及常见状态码误用。
- `npm run build` 构建后执行 `node scripts/check-docs.mjs --dist`。检查专题覆盖、原始代码块、标题、页面噪声、精简版和应用模板。任一检查失败都会阻止 Pages 部署。
- 新页面使用唯一、单行的标题。新增目录时在 `astro.config.mjs` 的 `customSets` 中加入对应专题。发布新版时将版本历史首个正式版本与四个快速开始一起更新。
- 这些检查针对文档结构和示例片段，不编译 Java，也不检查外站、锚点或运行时行为。示例变更仍需按对应章节执行验证。

当前 `package.json` 与 `package-lock.json` 的依赖声明存在漂移。在锁文件重新生成并验证之前，不要把 `npm ci` 或构建视为已通过；具体问题和处理状态见 [DOCS_REVIEW.md](./DOCS_REVIEW.md)。

## 目录结构

```text
pages/
├── public/                  # 不经内容处理的静态资源
├── src/
│   ├── assets/              # 由 Astro 处理的图片等资源
│   ├── content/
│   │   └── docs/            # 正式文档（MDX）
│   └── styles/              # 站点样式
├── astro.config.mjs         # Starlight 插件与站点配置
├── sidebar.mjs              # 文档导航与阅读顺序
├── package.json
└── package-lock.json
```

源文件按以下目录组织，侧边栏由 `sidebar.mjs` 独立编排：

- `guides/`：认识 Feat 与设计原理
- `building/`：从第一个接口到完整业务应用
- `practices/`：安全、部署、性能、测试等工程实践
- `cloud/`：Feat Cloud
- `ai/`：Feat AI
- `server/`：Feat Core 服务端
- `client/`：Feat Core 客户端
- `appendix/`：附录

新增页面时，按同目录页面的写法添加 frontmatter，至少包含 `title`、`description`，并在 `sidebar.mjs` 中为该页面设置唯一的导航入口。阅读顺序由该文件决定，其他学习路径通过正文链接复用页面。运行 `npm run check:docs` 检查遗漏、重复和无效路径。

## 文档维护约定

- **信息效率优先**：每页只解决一个主要问题；开头先给结论、适用场景或完成目标，不用长篇背景铺垫。
- **先给可执行路径**：优先呈现前置条件、最小步骤、关键代码和验证方式；原理解释只保留理解和避坑所必需的部分。
- **避免重复**：概念、配置和 API 只在权威页面完整解释一次；其他页面用简短总结并链接过去，不复制整段说明。
- **按需深入**：基础路径与进阶细节分开；不影响读者完成当前任务的边界信息，放到提示或独立专题。
- **兼顾人和 AI**：使用明确标题、稳定术语、短段落和有意义的表格；代码块标注文件名，说明输入、输出与运行方式。
- **让内容可验证**：教程明确列出预期结果和关键失败场景；没有实际运行验证的内容，不写成已验证结论。
- 先读当前实现和已有文档，再动笔；源码与文档冲突时，以当前源码为准。
- 示例必须对应真实 API，不能只保证看起来像 Java 或 Spring。
- 解释行为时，区分 Feat Core 与 Feat Cloud，不要把两套编程模型混为一谈。
- 新发现的文档缺口登记到仓库根目录的 `pages/DOCS_GAPS.md`；全量审查结论记录在 `pages/DOCS_REVIEW.md`。
- 页面内容尽量保持 Markdown/PDF 友好，避免为了网页交互而引入不必要的复杂组件。
- AI 文本路由直接读取 Astro docs 集合，专题规则和精简版选材见 `scripts/ai-docs.mjs`。不从页面 HTML 反推代码。新增 MDX 组件时保留有意义的正文，展示标签只在代码围栏外清理。
- 每个专题和 `llms-full.txt` 按来源 URL 逐页对照 MDX。围栏的语言、文件名、顺序、内容和重复次数均须一致，包括折叠、缩进及波浪线围栏。
- `llms-small.txt` 选取 Cloud、Core 服务端和 AI 三份完整快速开始及常见约束。默认上限 32 KiB，超出时先检查选材，禁止截断代码。新专题上线时保留旧链接，检查 `llms.txt` 指向的实际文件。
- 面向 Feat Cloud 业务项目的 AI 编程指南位于 `building/ai-coding-guide.mdx`；可复制的项目级 `AGENTS.md` 模板位于 `public/feat-cloud-AGENTS.md`。注意它与仓库根目录供框架贡献者使用的 `AGENTS.md` 不是同一份文件。

## 部署

推送涉及 `pages/**` 的提交到 `master` 后，GitHub Actions 中的 Pages 工作流会构建并部署文档站点。工作流定义位于仓库根目录的 `.github/workflows/pages.yml`。

## 示例工程下载与验收

三个 ZIP 都由 `scripts/project-zips.mjs` 在 Astro 构建时生成。快速开始与完整任务工程直接提取教程代码。双用户工程仅打包 `examples/task-app` 的运行、验收及说明文件，新增文件时同步检查打包清单。

构建后使用 JDK 17、Maven 和 Python 3.9+，在 pages 目录执行 `bash scripts/verify-quickstart.sh` 和 `bash scripts/verify-task-downloads.sh`。保持 8080、18081、18082、18089 空闲。Pages 部署前会在临时目录验证发布包，任一步失败会阻止部署。


### 双语教程 / Bilingual tutorials

中文仍使用原路径，英文位于 `src/content/docs/en/` 并以 `/feat/en/` 发布。新增或更新教程时，同时维护对应页面和 `scripts/english-titles.mjs`。代码示例在两种语言中保持一致；历史版本片段不受此约束。英文 AI 专题与中文复用分类路径但独立导出，避免在同一份全文中混合两种语言。

The locale switch maps corresponding pages. Run `npm run check:docs` for locale parity, navigation, example and AI export checks; run `npm run build` for the rendered site and downloads. Generated reference sections in both locales use the same source inventory.
