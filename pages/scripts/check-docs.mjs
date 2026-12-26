import { englishExportsFor, englishTopics } from './ai-docs-en.mjs'
import { checkExports } from './check-ai-docs.mjs'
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
  const localizedTitle = (route.startsWith('en/') ? 'en:' : 'zh:') + title
  check(!titles.has(localizedTitle), path + ': ambiguous llms-full heading: ' + title)
  check(!docs.has(route), path + ': duplicate route ' + route)
  titles.add(localizedTitle)
  docs.set(route, { source, title, path })
}
const listed = new Set()
function visit(items) {
  for (const item of items) {
    if (item.items) {
      visit(item.items)
      continue
    }
    if (item.link?.startsWith('https://')) continue
    const route = item.slug ?? item.link.replace(/^\/|\/$/g, '')
    check(docs.has('en/' + route), 'Missing English counterpart: ' + route)
    check(docs.has(route), 'Unknown sidebar route: ' + route)
    check(!listed.has(route), 'Duplicate sidebar route: ' + route)
    listed.add(route)
  }
}
visit(sidebar)
for (const route of docs.keys()) check(listed.has(route.replace(/^en\//, '')), 'Missing sidebar route: ' + route)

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

// Keep localized runtime examples aligned with the original; historical snippets
// in release notes are intentionally not current tutorials.
const runnableFences = /^([ \t]*)(`{3,}|~{3,})(?:java|xml|yaml|yml|bash|shell|sql|json|properties|http)\b[^\n]*\n[\s\S]*?^\1\2[ \t]*$/gm
for (const route of listed) {
  if (route === 'guides/version_history') continue
  const original = docs.get(route)?.source.match(runnableFences) ?? []
  const english = docs.get('en/' + route)?.source.match(runnableFences) ?? []
  check(JSON.stringify(original) === JSON.stringify(english), 'English runnable examples differ: ' + route)
}

const englishEntries = [...docs].map(([id, {source, title}]) => {
  const [, meta, body] = source.match(/^\s*---\n([\s\S]*?)\n---\n([\s\S]*)$/)
  return { id, data: { title, description: meta.match(/^description: (.+)$/m)?.[1].replace(/^"|"$/g, '') }, body }
})
const englishFiles = ['llms.txt', 'llms-full.txt', 'llms-small.txt', ...englishTopics.map(t => '_llms-txt/' + t.slug + '.txt')]
const generatedEnglish = new Map(englishFiles.map(name => [name, englishExportsFor(englishEntries, name)]))
const covered = new Set()
for (const name of englishFiles.filter(name => name.startsWith('_llms-txt/'))) {
  const content = generatedEnglish.get(name)
  const markers = [...content.matchAll(/^Source: https:\/\/smartboot\.tech\/feat\/en\/(.+)\/$/gm)]
  check(markers.length > 0, 'Empty English topic: ' + name)
  for (const [, route] of markers) covered.add(route)
}
for (const route of listed) check(covered.has(route), 'English topic coverage: ' + route)
check(Buffer.byteLength(generatedEnglish.get('llms-small.txt')) <= 32 * 1024, 'English quick-reference size budget')

const page = route => docs.get(route)?.source ?? ''
const agents = ['../AGENTS.md', 'public/feat-cloud-AGENTS.md', 'public/feat-cloud-AGENTS-en.md']
const inputs = [...docs.values(), ...agents.map(path => ({ path, source: read(path) }))]
const assets = new Set(['hello-cloud.zip', 'task-app.zip', 'task-app-auth.zip', 'llms.txt', 'llms-full.txt', 'llms-small.txt', 'feat-cloud-AGENTS.md', 'feat-cloud-AGENTS-en.md', 'en/llms.txt', 'en/llms-full.txt', 'en/llms-small.txt'])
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
  // Both landing pages must be real homepages, not redirects to the tutorial.
  for (const [prefix, lang, other] of [['', 'zh-CN', 'en/'], ['en/', 'en', '']]) {
    const html = read(join('dist', prefix, 'index.html'))
    const url = 'https://smartboot.tech/feat/' + prefix
    check(html.includes('lang="' + lang + '"') && html.includes('data-locale="' + lang + '"'), 'Homepage locale: ' + lang)
    check(!/http-equiv="refresh"/i.test(html), 'Homepage must not redirect: ' + lang)
    const main = html.match(/<main\b[^>]*>([\s\S]*?)<\/main>/)?.[1] ?? ''
    if (prefix) {
      check(main.includes('Build lighter') && !/\p{Script=Han}/u.test(main), 'Untranslated English homepage content')
      check(html.includes('Copy full code') && html.includes('Pause animation'), 'English interactive homepage labels')
    }
    check(html.includes('rel="canonical" href="' + url + '"'), 'Homepage canonical: ' + lang)
    for (const [locale, target] of [['zh-CN', ''], ['en', 'en/']]) {
      check(html.includes('hreflang="' + locale + '" href="https://smartboot.tech/feat/' + target + '"'), 'Homepage alternate: ' + lang + ' -> ' + locale)
    }
    const anchors = html.match(/<a\b[^>]*>/g) ?? []
    check(anchors.some(tag => /class="language(?: |")/.test(tag) && tag.includes('href="/feat/' + other + '"')), 'Homepage language switch: ' + lang)
    for (const route of ['guides/', 'cloud/', 'server/', 'ai/', 'building/ai-coding-guide/', 'appendix/benchmark/', 'building/first-business-application/', 'sponsors/', 'llms.txt']) {
      check(anchors.some(tag => tag.includes('href="/feat/' + prefix + route + '"')), 'Homepage localized link: ' + prefix + route)
    }
    for (const anchor of anchors) {
      const target = anchor.match(/href="\/feat\/([^"]*)"/)?.[1]
      if (target === undefined || /class="language(?: |")/.test(anchor)) continue
      check(!target || target === 'en/' || docs.has(target.replace(/\/$/, '')) || assets.has(target), 'Broken homepage link: ' + target)
      check(prefix ? target.startsWith(prefix) : !target.startsWith('en/'), 'Cross-language homepage link: ' + target)
    }
    const guide = read(join('dist', prefix, 'guides', 'index.html'))
    check((guide.match(/<a\b[^>]*>/g) ?? []).some(tag => tag.includes('class="site-title ') && tag.includes('href="/feat/' + prefix + '"')), 'Documentation home link: ' + lang)
    for (const id of ['examples', 'performance', 'sample-0', 'sample-1', 'sample-2']) {
      check(html.includes('id="' + id + '"'), 'Missing homepage section: ' + lang + ' ' + id)
    }
  }
  checkExports(new Map([...docs].filter(([route]) => !route.startsWith('en/'))), read, check)
  check(read('dist/feat-cloud-AGENTS-en.md') === read('public/feat-cloud-AGENTS-en.md'), 'published English template differs')
  for (const name of englishFiles) {
    const actual = read('dist/en/' + name)
    const expected = generatedEnglish.get(name)
    const markers = text => text.match(/^Source: .+$/gm) ?? []
    check(JSON.stringify(markers(actual)) === JSON.stringify(markers(expected)), 'English export page order differs: ' + name)
    check(JSON.stringify(actual.match(runnableFences) ?? []) === JSON.stringify(expected.match(runnableFences) ?? []), 'English export code differs: ' + name)
  }
  const fullEnglish = read('dist/en/llms-full.txt')
  for (const route of listed) {
    check(fullEnglish.includes('Source: https://smartboot.tech/feat/en/' + route + '/'), 'Missing English full export: ' + route)
    check(/<html[^>]*lang="en"/.test(read(join('dist/en', route, 'index.html'))), 'English page language: ' + route)
  }
  check(!fullEnglish.includes('来源：https://smartboot.tech/feat/'), 'English full export contains Chinese page source markers')
  check(!read('dist/llms-full.txt').includes('Source: https://smartboot.tech/feat/en/'), 'Chinese full export contains English pages')
  check(read('dist/feat-cloud-AGENTS.md') === read(agents[1]), 'published application template differs')
}
if (failures.length) {
  console.error(failures.join('\n'))
  process.exitCode = 1
} else console.log('Checked ' + docs.size + ' docs, three AGENTS files and examples for ' + version)
