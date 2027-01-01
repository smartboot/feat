import { base, topics, includesPage, markdown } from './ai-docs.mjs'
const en = base + 'en/'
const labels = [
  ['architecture', 'Architecture', 'Layers, request lifecycle, thread model, AOT and technology selection'],
  ['getting-started', 'Getting started', 'Learning paths, requirements, versions and licensing'],
  ['cloud-quick-start', 'Feat Cloud quick start', 'Start annotation-driven application development'],
  ['ai-assisted-development', 'Develop with AI', 'Generate, compile and verify Cloud applications'],
  ['business-applications', 'Business applications', 'From the first endpoint to complete business examples'],
  ['cloud', 'Feat Cloud', 'Controller, beans, configuration, database, OTLP and runtime'],
  ['production', 'Production practices', 'Migration, security, deployment, performance and testing'],
  ['ai', 'Feat AI', 'Models, embeddings, agents and tools'],
  ['core', 'Feat Core', 'HTTP server, client and network capabilities'],
  ['reference', 'Technical reference', 'Annotations, configuration, API constraints and benchmarks'],
]
export const englishTopics = topics.map((topic, i) => {
  const [slug, label, description] = labels[i]
  return { ...topic, slug, label, description }
})
const license = 'Core and AI are Apache 2.0. Enterprise use of Cloud requires a Feat Cloud License through sponsorship.'
const links = '[Full documentation](' + en + 'llms-full.txt) · [Quick reference](' + en + 'llms-small.txt) · [AGENTS.md template](' + base + 'feat-cloud-AGENTS-en.md)'
function page(entry) {
  const url = base + entry.id + '/'
  return ['# ' + entry.data.title, 'Source: ' + url, '> ' + entry.data.description, markdown(entry.body, url)].join('\n\n')
}
export function englishExportsFor(entries, name) {
  const docs = entries.filter(doc => doc.id.startsWith('en/'))
  const get = id => docs.find(doc => doc.id === 'en/' + id)
  if (name === 'llms.txt') return [
    '# Feat developer documentation (English)', license,
    'Check the project dependency version before selecting APIs. Topic files contain complete English pages; use full text for cross-module work.',
    links, '## Select a topic',
    englishTopics.map(t => '- [' + t.label + '](' + en + '_llms-txt/' + t.slug + '.txt): ' + t.description).join('\n'),
    '[Chinese documentation](' + base + 'llms.txt)',
  ].join('\n\n') + '\n'
  if (name === 'llms-small.txt') {
    const limits = get('reference/api-limits').body.match(/^\| Scenario \| Constraint and correct usage \|\n(?:\|.*\n)+/m)?.[0]
    const cloud = get('building/ai-coding-guide').body.match(/^\| Requirement \| Feat Cloud \| Do not assume \|\n(?:\|.*\n)+/m)?.[0]
    if (!limits || !cloud) throw Error('Missing English constraints table')
    return ['# Feat coding quick reference (English)', license, links, 'Check your POM before using master-only APIs.', '## API constraints', markdown(limits, en), '## Cloud annotations', markdown(cloud, en), '[Native observability (OTLP, master only)](' + en + 'cloud/otlp/)', ...['cloud', 'server', 'ai'].map(id => page(get(id)))].join('\n\n') + '\n'
  }
  const topic = englishTopics.find(t => name === '_llms-txt/' + t.slug + '.txt')
  if (!topic && name !== 'llms-full.txt') throw Error('Unknown English AI export: ' + name)
  return [topic?.description || 'Feat full English documentation', license,
    ...docs.filter(doc => !topic || includesPage(topic, doc.id.slice(3))).sort((a, b) => a.id.localeCompare(b.id, 'en')).map(page)
  ].join('\n\n') + '\n'
}
