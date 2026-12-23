import { sidebar } from '../sidebar.mjs'
// Run from pages/ with Node 24. No network or installed packages required.
import { globSync, readFileSync } from 'node:fs'
import { join } from 'node:path'

const read = path => readFileSync(path, 'utf8').replaceAll('\r\n', '\n')
const failures = []
function check(ok, message) {
  if (!ok) failures.push(message)
}
const docs = new Map()
const titles = new Set()
for (const path of globSync('**/*.{md,mdx}', { cwd: 'src/content/docs' }).sort()) {
  const source = read(join('src/content/docs', path))
  const meta = source.match(/^\s*---\n([\s\S]*?)\n---/u)?.[1] ?? ''
  if (/^draft:\s*true\s*$/m.test(meta)) continue
  const field = key => meta.match(new RegExp('^' + key + ':[ \\t]*(.+)$', 'm'))?.[1].trim().replace(/^(['"])(.*)\1$/, '$2')
  const title = field('title')
  const route = field('slug') ?? path.replace(/\.mdx?$/, '').replace(/(^|\/)index$/, '')
  check(title && field('description'), path + ': missing title or description')
  check(!titles.has(title), path + ': ambiguous llms-full heading: ' + title)
  check(!docs.has(route), path + ': duplicate route ' + route)
  titles.add(title)
  docs.set(route, { source, title, path })
}
const listed = new Set()
function visit(items) {
  for (const item of items) {
    if (item.items) {
      visit(item.items)
      continue
    }
    if (item.link.startsWith('https://')) continue
    const route = item.link.replace(/^\/|\/$/g, '')
    check(docs.has(route), 'Unknown sidebar route: ' + route)
    check(!listed.has(route), 'Duplicate sidebar route: ' + route)
    listed.add(route)
  }
}
visit(sidebar)
for (const route of docs.keys()) check(listed.has(route), 'Missing sidebar route: ' + route)

// Custom lesson links override sidebar order. Verify both source and rendered destinations.
for (const [route, { source, path }] of docs) {
  const meta = source.split('\n---')[0]
  const links = meta.matchAll(/^(prev|next):\n  label: .+\n  link: (\S+)/gm)
  for (const [, direction, href] of links) {
    const target = href.match(/^\/feat\/(.+)\/$/)?.[1]
    check(target !== route && docs.has(target), path + ': invalid ' + direction + ' link ' + href)
    if (process.argv.includes('--dist')) {
      const html = read(join('dist', route, 'index.html'))
      const anchors = html.match(/<a\b[^>]*>/g) ?? []
      check(anchors.some(tag => tag.includes('rel="' + direction + '"') && tag.includes('href="' + href + '"')),
        path + ': missing rendered ' + direction + ' link ' + href)
    }
  }
}

const page = route => docs.get(route)?.source ?? ''
const agents = ['../AGENTS.md', 'public/feat-cloud-AGENTS.md']
const inputs = [...docs.values(), ...agents.map(path => ({ path, source: read(path) }))]
const assets = new Set(['hello-cloud.zip', 'llms.txt', 'llms-full.txt', 'llms-small.txt', 'feat-cloud-AGENTS.md'])
for (const { path, source } of inputs) {
  // Ignore literal URLs and intentional counterexamples in fenced code.
  const prose = source.replace(/^\x60{3}[^\n]*\n[\s\S]*?^\x60{3}\s*$/gm, '')
  const links = /(?:\]\(\/feat\/|https:\/\/smartboot\.tech\/feat\/)([\w./-]*)/g
  for (const [, target] of prose.matchAll(links)) {
    const route = target.replace(/\/$/, '')
    check(!route || docs.has(route) || assets.has(route), path + ': broken /feat/' + target)
  }
  for (const [, code] of source.matchAll(/^\x60{3}java\b[^\n]*\n([\s\S]*?)^\x60{3}/gm)) {
    check(!/\.setHttpStatus\(\s*\d+\s*\)/.test(code), path + ': use HttpStatus or (int, String)')
  }
}
for (const path of agents) {
  const source = read(path)
  for (const token of ['llms.txt', 'llms-full.txt', 'mvn clean compile', 'Feat Cloud License', 'setHttpStatus(int, String)']) {
    check(source.includes(token), path + ': missing ' + token)
  }
}

const version = page('guides/version_history').match(/^## v(\d+\.\d+\.\d+)\b/m)?.[1]
check(version, 'guides/version_history: missing release')
for (const [route, artifact] of Object.entries({server: 'feat-core', client: 'feat-core', ai: 'feat-ai'})) {
  const pom = page(route).replace(/\s+/g, '')
  check(pom.includes('<artifactId>' + artifact + '</artifactId><version>' + version + '</version>'),
    route + ': expected ' + artifact + ' ' + version)
}
const sample = read('examples/task-app/pom.xml')
check(sample.includes('<feat.version>' + version + '</feat.version>'), 'task-app: check published Feat version')
const cloud = page('cloud')
check(cloud.includes('<feat.version>' + version + '</feat.version>'), 'cloud: expected ' + version)
for (const artifact of ['feat-cloud', 'feat-cloud-starter']) {
  const dependency = [...cloud.matchAll(/<dependency>([\s\S]*?)<\/dependency>/g)]
    .map(match => match[1]).find(dep => dep.includes('<artifactId>' + artifact + '</artifactId>'))
  check(dependency?.includes('<version>${feat.version}</version>') &&
    (artifact !== 'feat-cloud-starter' || dependency.includes('<scope>provided</scope>')),
    'cloud: check dependency ' + artifact)
}
const route = cloud.match(/@RequestMapping\("([^"]+)"\)/)?.[1]
const body = cloud.match(/return "([^"]+)";/)?.[1]
const home = read('src/components/FeatHomePage.astro').split('id="sample-0"')[1]?.split('</article>')[0] ?? ''
const bootstrap = cloud.match(/\x60{3}java title="Bootstrap.java"\n([\s\S]*?)\n\x60{3}/)?.[1]
const homeCode = home.match(/<code is:raw>([\s\S]*?)<\/code>/)?.[1].replace(/<[^>]+>/g, '')
check(bootstrap && homeCode === bootstrap && home.includes('GET ' + route + '<span>200 OK · ' + body + '</span>'),
  'Homepage Cloud example differs from the quick start')
for (const path of ['cloud', 'building/first-business-application', 'cloud/mybatis']) {
  check(page(path).includes('\nmvn clean compile exec:exec\n'), path + ': check quick start command')
}
const test = page('practices/testing').split('title="CloudApiTest.java"')[1] ?? ''
check(route && body && test.includes('.get("' + route + '")') &&
  test.includes('assertEquals("' + body + '", response.body())'), 'CloudApiTest differs from Cloud quick start')
for (const path of ['../AGENTS.md', 'src/content/docs/guides/system-requirements.mdx']) {
  const source = read(path)
  check(source.includes(route) && source.includes(body), path + ': check Cloud path and response')
}
for (const route of ['ai', 'ai/chat', 'ai/agent', 'ai/memory', 'ai/mcp-tools']) {
  check(page(route).includes('System.getenv("DEMO_MODEL")'), route + ': check DEMO_MODEL')
}

if (process.argv.includes('--dist')) {
  const index = read('dist/llms.txt')
  const full = read('dist/llms-full.txt')
  // The Markdown exporter may repeat blank lines inside code fences.
  const compact = text => text.replace(/\n+/g, '\n')
  const exported = compact(full)
  check(full.includes('hello Feat Cloud') && full.includes('DEMO_MODEL'), 'llms-full.txt: missing example content')
  for (const { source, path } of docs.values()) {
    for (const [, example] of source.matchAll(/<details[^>]*>([\s\S]*?)<\/details>/g)) {
      for (const [, , code] of example.matchAll(/^(```|~~~)[^\n]*\n([\s\S]*?)\n\1[ \t]*$/gm)) {
        check(exported.includes(compact(code)), path + ': collapsed example incomplete in llms-full.txt')
      }
    }
  }
  const headings = new Set(full.split('\n').filter(line => line.startsWith('# ')))
  for (const { title, path } of docs.values()) {
    check(headings.has('# ' + title), path + ': missing from llms-full.txt')
  }
  for (const token of ['llms-full.txt', 'feat-cloud-AGENTS.md', 'Feat Cloud License']) {
    check(index.includes(token), 'llms.txt: missing ' + token)
  }
  check(read('dist/feat-cloud-AGENTS.md') === read(agents[1]), 'published application template differs')
  const covered = new Set()
  const sets = [...index.matchAll(/\[([^\]]+)\]\(([^)]*\/_llms-txt\/[^)]+\.txt)\)/g)]
  for (const label of ['开始使用 Feat Cloud', 'AI 辅助开发 Feat Cloud', '技术参考', '理解 Feat']) {
    check(sets.some(([_, name]) => name === label), 'llms.txt: missing ' + label)
  }
  for (const [, label, href] of sets) {
    const url = new URL(href)
    check(url.href.startsWith('https://smartboot.tech/feat/_llms-txt/'), 'unexpected set URL: ' + href)
    const file = decodeURIComponent(url.pathname).replace(/^\/feat\//, 'dist/')
    const content = read(file)
    const names = content.split('\n').filter(line => line.startsWith('# ')).map(line => line.slice(2))
    check(names.some(name => titles.has(name)), label + ': empty topic')
    if (label === '理解 Feat') {
      for (const [route, doc] of docs) {
        if (route.startsWith('architecture/')) check(names.includes(doc.title), label + ': missing ' + route)
      }
    }
    if (label === '技术参考') {
      for (const key of ['@RequestMapping', 'server.session.store-type', 'setHttpStatus']) {
        check(content.includes(key) && full.includes(key), 'Missing reference content: ' + key)
      }
    }
    for (const name of names) covered.add(name)
    if (label === '开始使用 Feat Cloud') check(names.includes(docs.get('cloud').title), label + ': missing Cloud')
    if (label === 'AI 辅助开发 Feat Cloud') check(names.includes(docs.get('building/ai-coding-guide').title), label + ': missing AI guide')
  }
  for (const title of titles) check(covered.has(title), 'No topic includes ' + title)
  console.log('Checked ' + sets.length + ' topic files')
}
if (failures.length) {
  console.error(failures.join('\n'))
  process.exitCode = 1
} else console.log('Checked ' + docs.size + ' docs, two AGENTS files and examples for ' + version)
