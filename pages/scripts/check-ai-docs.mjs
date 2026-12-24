import { topics, includesPage, base } from './ai-docs.mjs'

// Compare entire fences per page, including language, title, whitespace and duplicates.
// A matching example on a different page must not mask a missing one.
const fence = /^([ \t]*)(`{3,}|~{3,})[^\n]*\n[\s\S]*?^\1\2[ \t]*$/gm
const blocks = text => text.match(fence) ?? []
const prose = text => text.replace(fence, '')
const pageMarker = /^# (.+)\n\n来源：(\S+)$/gm

export function checkExports(docs, read, check) {
  const index = read('dist/llms.txt')
  const covered = new Set()
  const links = [...index.matchAll(/\[([^\]]+)\]\(([^)]*\/_llms-txt\/[^)]+\.txt)\)/g)]
  check(links.length === topics.length, 'llms.txt: unexpected topic count')
  for (const token of ['llms-full.txt', 'llms-small.txt', 'feat-cloud-AGENTS.md', 'Feat Cloud License']) {
    check(index.includes(token), 'llms.txt: missing ' + token)
  }

  function verify(file, routes) {
    const text = read('dist/' + file)
    const plain = prose(text)
    check(!/Section titled|<\/?(?:SYSTEM|details|summary|Aside|Steps|SponsorAside|img)\b|^import .* from |\]\((?:\/feat\/|#)/m.test(plain),
      file + ': UI markup, heading noise or unresolved link')
    const pages = [...text.matchAll(pageMarker)]
    check(pages.length === routes.length, file + ': unexpected page count')
    const byUrl = new Map(pages.map((m, i) => [m[2], {
      title: m[1], body: text.slice(m.index, pages[i + 1]?.index)
    }]))
    let count = 0
    for (const route of routes) {
      const source = docs.get(route)
      const actual = byUrl.get(base + route + '/')
      const label = file + ' / ' + route
      check(actual && source && actual.title === source.title, label + ': missing page or wrong title')
      if (!actual || !source) continue
      const expected = blocks(source.source)
      const got = blocks(actual.body)
      check(got.length === expected.length, label + ': expected ' + expected.length + ' code blocks, got ' + got.length)
      expected.forEach((block, i) => check(block === got[i], label + ': changed block ' + (i+1) + ' ' + block.split('\n')[0]))
      count += expected.length
      const headings = content => prose(content).match(/^#{2,6} .+$/gm) ?? []
      check(headings(source.source).length === headings(actual.body).length, label + ': broken Markdown headings')
    }
    return { text, count }
  }

  check(!/Section titled|<SYSTEM>|\]\(\/feat\//.test(index), 'llms.txt: page noise or unresolved link')
  const all = [...docs.keys()]
  const full = verify('llms-full.txt', all)
  for (const topic of topics) {
    const file = '_llms-txt/' + topic.slug + '.txt'
    check(links.some(([, name, href]) => name === topic.label && decodeURI(href) === base + file),
      'llms.txt: incorrect link for ' + topic.label)
    const routes = all.filter(route => includesPage(topic, route))
    check(routes.length > 0, file + ': empty topic')
    const { text } = verify(file, routes)
    routes.forEach(route => covered.add(route))
    for (const route of routes) {
      const marker = '来源：' + base + route + '/\n'
      const content = text.split(marker)[1]?.split(/\n# [^\n]+\n\n来源：/)[0].trim()
      check(content && full.text.includes(marker + '\n' + content), file + ': inconsistent with full export: ' + route)
    }
    if (topic.label === '技术参考') {
      for (const key of ['@RequestMapping', 'server.session.store-type', 'setHttpStatus']) {
        check(text.includes(key) && full.text.includes(key), 'Missing reference content: ' + key)
      }
    }
  }
  for (const route of all) check(covered.has(route), 'No topic includes ' + route)
  const small = verify('llms-small.txt', ['cloud', 'server', 'ai']).text
  for (const key of ['exec-maven-plugin', 'mvn clean compile exec:exec', 'hello Feat Cloud',
    'HelloFeat', 'DEMO_MODEL', 'setHttpStatus', 'cancel(true)', '@Autowired', 'Feat Cloud License']) {
    check(small.includes(key) && full.text.includes(key), 'Missing quick reference: ' + key)
  }
  check(Buffer.byteLength(small) <= 32 * 1024, 'llms-small.txt exceeds the 32 KiB quick reference budget')
  console.log('Checked ' + topics.length + ' topics against ' + full.count + ' source code blocks')
}
