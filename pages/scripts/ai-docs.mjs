// AI exports read the same MDX as the website, before UI components hide content.
export const base = 'https://smartboot.tech/feat/'
export const topics = [
  { label: '理解 Feat', description: '架构分层、请求生命周期、线程模型、AOT 与技术选型', paths: ['architecture/**'] },
  { label: '认识 Feat', description: '入门路线、系统要求、版本与授权', paths: ['guides', 'guides/**', 'sponsors'] },
  { label: '开始使用 Feat Cloud', description: '从 Cloud 快速开始，进入注解式业务应用开发', paths: ['cloud'] },
  { label: 'AI 辅助开发 Feat Cloud', description: '让 AI 编程助手依据官方知识生成、编译和验证 Feat Cloud 应用', paths: ['building/ai-coding-guide'] },
  { label: '构建业务应用', description: '从第一个接口到完整业务案例', paths: ['building', 'building/**'] },
  { label: 'Feat Cloud 开发指南', description: 'Controller、Bean、配置、数据库、OTLP 与 Cloud 运行模型', paths: ['cloud', 'cloud/**'] },
  { label: '生产实践', description: '迁移、安全、部署、性能、测试与故障排查', paths: ['practices/**'] },
  { label: 'Feat AI', description: '模型、Embedding、Agent 与工具协作能力', paths: ['ai', 'ai/**'] },
  { label: 'Feat Core', description: 'HTTP Server、HTTP Client 与底层网络能力', paths: ['server', 'server/**', 'client', 'client/**'] },
  { label: '技术参考', description: '注解、配置项、API 使用限制、HTTP 常量与性能测试', paths: ['reference/**', 'appendix/**', 'server/http-constants'] },
].map(topic => ({ ...topic, slug: topic.label.toLowerCase().replaceAll(' ', '-') }))

export function includesPage(topic, route) {
  return topic.paths.some(path => path.endsWith('/**') ? route.startsWith(path.slice(0, -2)) : route === path)
}

const topicLink = ({ label, slug, description }) =>
  '- [' + label + '](' + base + '_llms-txt/' + encodeURIComponent(slug) + '.txt)：' + description

const license = 'Core 与 AI 采用 Apache 2.0。企业使用 Cloud 需通过项目赞助获取 Feat Cloud License。'
function index() {
  return [
    '# Feat 开发文档',
    license,
    '[English documentation](' + base + 'en/llms.txt)',
    '先核对项目依赖版本。专题包含对应页面的完整示例，跨模块查阅可用全文。',
    '- [编程速查](' + base + 'llms-small.txt)：Cloud、Core、AI 入门示例和高频 API 限制\n' +
    '- [全量文档](' + base + 'llms-full.txt)\n' +
    '- [Cloud 应用 AGENTS.md 模板](' + base + 'feat-cloud-AGENTS.md)',
    '## 按任务选择专题',
    topics.map(topicLink).join('\n'),
    '[版本历史](' + base + 'guides/version_history/) · [授权说明](' + base + 'sponsors/)',
  ].join('\n\n') + '\n'
}

// Never transform code, including indented fences in release notes.
export function markdown(body, url) {
  const output = []
  let fence
  for (const line of body.replaceAll('\r\n', '\n').split('\n')) {
    if (fence) {
      output.push(line)
      if (line.trim() === fence) fence = undefined
      continue
    }
    fence = line.match(/^\s*(`{3,}|~{3,})/)?.[1]
    if (fence) {
      output.push(line)
      continue
    }
    if (/^\s*(?:import .* from |\{\/\*|<\/?(?:Steps|details|SponsorAside|SponsorsList|WechatArticleGallery|OtlpFlow|img)\b|<\/Aside>)/.test(line)) continue
    const text = line
      .replace(/<summary>(.*?)<\/summary>/g, '**$1**')
      .replace(/<Aside type="(\w+)"(?: title="([^"]+)")?>/, (_, type, title) =>
        '**' + (title || (type === 'tip' ? '提示' : '注意')) + '**')
      .replace(/!\[[^\]]*\]\(\.\/img\/[^)]+\)/g, '')
      .replace(/\]\((\/feat\/[^)\s]*|#[^)\s]+)\)/g, (_, path) => '](' + new URL(path, url).href + ')')
    if (text.trim() || output.at(-1)) output.push(text.trimEnd())
  }
  if (fence) throw Error('Unclosed code fence: ' + url)
  return output.join('\n').trim()
}

function page(entry) {
  const url = base + entry.id + '/'
  return ['# ' + entry.data.title, '来源：' + url, '> ' + entry.data.description, markdown(entry.body, url)].join('\n\n')
}

function small(docs) {
  const get = id => docs.find(doc => doc.id === id)
  const limits = get('reference/api-limits')
  const cloud = get('building/ai-coding-guide').body.match(/^\| 需求 \| Feat Cloud 的写法 .*\n(?:\|.*\n)+/m)?.[0]
  const table = limits.body.match(/^\| 场景 \| 约束与正确用法 \|\n(?:\|.*\n)+/m)?.[0]
  if (!table || !cloud) throw Error('Missing API constraints table')
  return [
    '# Feat 编程速查',
    license,
    '按项目 POM 选择版本。速查表来自 master，使用仅开发分支提供的 API 前请核对[版本历史](' + base + 'guides/version_history/)。',
    '业务接口选 Cloud，直接处理 HTTP 选 Core，接入模型选 AI。以下三份示例相互独立，Cloud 和 Core 默认都监听 8080。',
    '## 常见 API 约束',
    markdown(table, base),
    '## Cloud 注解与常见误用',
    markdown(cloud, base),
    '## 开发任务',
    '[任务接口](' + base + 'building/first-business-application/) → [持久化](' + base + 'cloud/mybatis/) → [测试](' + base + 'practices/testing/) → [部署](' + base + 'cloud/deployment/)',
    '[原生可观测性（OTLP，仅 master）](' + base + 'cloud/otlp/)',
    '[专题索引](' + base + 'llms.txt) · [完整文档](' + base + 'llms-full.txt) · [项目约定](' + base + 'feat-cloud-AGENTS.md)',
    ...['cloud', 'server', 'ai'].map(id => page(get(id))),
  ].join('\n\n') + '\n'
}

export function exportsFor(entries, name) {
  entries = entries.filter(entry => !entry.id.startsWith('en/'))
  if (name === 'llms.txt') return index()
  if (name === 'llms-small.txt') return small(entries)
  const topic = topics.find(t => name === '_llms-txt/' + t.slug + '.txt')
  if (!topic && name !== 'llms-full.txt') throw Error('Unknown AI export ' + name)
  const pages = entries.filter(doc => !topic || includesPage(topic, doc.id))
    .sort((a, b) => a.id.localeCompare(b.id, 'en'))
  return [topic?.description || 'Feat 完整开发文档', license, ...pages.map(page)].join('\n\n') + '\n'
}
