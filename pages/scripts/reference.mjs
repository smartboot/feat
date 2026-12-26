// Run from pages/. Extract declarations only, leaving editorial guidance intact.
import { globSync, readFileSync, writeFileSync } from 'node:fs'
import { englishReference } from './reference-en.mjs'
import assert from 'node:assert/strict'

import { execFileSync } from 'node:child_process'
import { resolve, relative, basename } from 'node:path'
const repo = resolve(process.argv[2] || '..')
const snapshot = 'scripts/release-reference.json'
const version = readFileSync('src/content/docs/guides/version_history.mdx','utf8').match(/^## v([\d.]+)/m)[1]
if (process.argv[2]) {
  const git = (...args) => execFileSync('git', ['-C', repo, ...args], { encoding: 'utf8' }).trim()
  assert.equal(git('rev-parse', 'HEAD'), git('rev-parse', 'refs/tags/v' + version + '^{commit}'))
  assert.equal(git('status', '--porcelain'), '', 'Use a clean release checkout')
}
const baseline = process.argv[2] ? {} : JSON.parse(readFileSync(snapshot, 'utf8'))
if (!process.argv[2]) assert.equal(baseline.version, version, 'Refresh release-reference.json')
const inventory = {}
function compare(name, body) {
  let section = ''
  const records = []
  for (const line of body.split('\n')) {
    if (line.startsWith('## ')) section = line.slice(3)
    if (/^(\| [`\[]|- \[|.*;\s*$)/.test(line)) {
      const item = line.replace(/\[([^\]]+)\]\([^)]+\)/g,'$1').replaceAll('`','')
      records.push(section + ' · ' + item)
    }
  }
  assert(records.length, name)
  inventory[name] = records.sort()
  if (process.argv[2]) return body
  const old = baseline[name]
  const added = records.filter(x => !old.includes(x))
  const removed = old.filter(x => !records.includes(x))
  const title = '## 正式版 [' + version + '](https://github.com/smartboot/feat/tree/v' + version + ') 与 master'
  const lines = [title, '']
  for (const [label, items] of [['仅 master', added], ['仅正式版', removed]]) {
    for (const item of items) lines.push('- **' + label + '** ' + code(item))
  }
  if (!added.length && !removed.length) lines.push('本页提取的声明与读取项一致。')
  lines.push('', '下文按 master 展示。变更前后分别列出，仅比较本页收录项，不判断方法体行为或二进制兼容性。', '', body)
  return lines.join('\n')
}

const code = s => '`' + s.replaceAll('|', '&#124;') + '`'
const root = module => repo + '/feat-' + module + '/src/main/java/tech/smartboot/feat/'
const read = path => readFileSync(path, 'utf8').replaceAll('\r\n', '\n')
const java = path => read(path).replace(/\/\*[\s\S]*?\*\/|^\s*\/\/.*$/gm, '')
const link = (path, label) => '[' + label + '](https://github.com/smartboot/feat/blob/master/' + relative(repo, path).replaceAll('\\','/') + ')'
const aot = root('cloud-aot') + 'cloud/'
const files = pattern => globSync(pattern, { cwd: aot }).sort().map(file => aot + file)
const outputs = new Map()
function render(name, body) {
  body = compare(name, body)
  const file = 'src/content/docs/reference/' + name + '.mdx'
  const source = read(file)
  const start = '{/* generated:start */}'
  const end = '{/* generated:end */}'
  assert(source.includes(start) && source.includes(end), file)
  for (const [path, translated] of [[file, body], [file.replace('/reference/', '/en/reference/'), englishReference(body)]]) {
    const text = read(path)
    assert(text.includes(start) && text.includes(end), path)
    outputs.set(path, text.split(start)[0] + start + '\n\n' + translated + '\n\n' + end + text.split(end)[1])
  }
}

const annotations = []
let pkg
for (const file of files('annotation/**/*.java')) {
  const source = java(file)
  const name = source.match(/public\s+@interface\s+(\w+)/)?.[1]
  if (!name) continue
  const current = source.match(/package\s+([\w.]+);/)[1]
  if (current !== pkg) {
    pkg = current
    annotations.push('\n## ' + (pkg.endsWith('.mcp') ? 'MCP' : pkg.endsWith('.interceptor') ? '方法拦截' : '应用与 HTTP') +
      '\n\n' + code(pkg) + '\n\n| 注解与源码 | 标注位置 | 成员声明与默认值 |\n|---|---|---|')
  }
  const target = source.match(/@Target\(([^)]+)\)/)[1].replace(/ElementType\.|[{}]/g, '')
  const attrs = [...source.matchAll(/^\s*([\w<>?., \[\]]+\(\)(?:\s+default\s+[^;]+)?);/gm)]
    .map(m => code(m[1].trim()))
  assert.equal(attrs.length, (source.split('@interface')[1].match(/;/g) ?? []).length, file)
  annotations.push('| ' + link(file, '@' + name) + ' | ' + code(target) + ' | ' + (attrs.join(' · ') || '无') + ' |')
}
assert(annotations.some(line => line.includes('@RequestMapping')))
render('annotations', annotations.join('\n').trim())

const api = [
  'core/server/HttpResponse', 'core/server/HttpRequest', 'core/client/HttpClient',
  'router/Router', 'router/Interceptor', 'ai/chat/ChatModel'
].map(path => root(path.startsWith('ai/') ? 'ai' : 'core') + path + '.java')
const server = root('core') + 'core/server/ServerOptions.java'
const sources = [...files('**/*.java'), server, ...api]
const output = execFileSync('java', [resolve('scripts/Reference.java')], {
  cwd: repo, encoding: 'utf8', maxBuffer: 16 * 1024 * 1024,
  input: sources.map(path => relative(repo, path).replaceAll('\\','/')).join('\n')
})
const config = new Map(), methods = new Map(), dynamic = new Set()
const rows = ['## 服务端字段', '', link(server, 'ServerOptions') + ' 的初值。可映射类型取自 CloudOptionsSerializer 的 availableTypes，数组按元素类型判断。', '',
  '| YAML 路径 | 类型 | Java 初值 |','|---|---|---|']
const serializer = files('**/CloudOptionsSerializer.java')[0]
const filter = java(serializer).match(/availableTypes\s*=([^;]+);/)[1]
const allowed = new Set([...filter.matchAll(/(\w+)\.class\.getName/g)].map(m => m[1]))
assert(allowed.size && output.includes('"$.server." + field.getName()'), 'Review server field mapping')
for (const line of output.trim().split(/\r?\n/)) {
  const [kind, path, name, type, value] = line.split('\t')
  const file = resolve(repo, path)
  const reader = link(file, path.split('/').pop().slice(0,-5))
  if (kind === 'key') {
    const key = name.replace(/\['([^']+)'\]/g, '.$1')
    if (!config.has(key)) config.set(key, new Set())
    config.get(key).add(reader)
  } else if (kind === 'field' && allowed.has(type.replace(/\[\]$/, ''))) {
    rows.push('| ' + code('server.' + name) + ' | ' + code(type) + ' | ' + code(value) + ' |')
  } else if (kind === 'dynamic') {
    dynamic.add('- ' + reader + ' → ' + code(name))
  } else if (kind === 'method' && api.includes(file) && path.endsWith('/'+name+'.java')) {
    if (!methods.has(file)) methods.set(file, [])
    methods.get(file).push(value)
  }
}
assert(config.has('feat.mybatis.path') && config.has('server.session.store-type'))
rows.push('', '## 处理器显式读取的键', '', '| YAML 路径 | 读取位置 |', '|---|---|')
for (const key of [...config.keys()].sort()) rows.push('| ' + code(key) + ' | ' + [...config.get(key)].join('、') + ' |')
rows.push('', '## 动态读取点', '', '下列是源码表达式，不能直接当作 YAML 键。服务端字段已在上表展开。paramName 来自业务字段或 @Value 路径，name 是读取函数的形参，固定调用参数已在上表列出。', '', ...[...dynamic].sort())
render('configuration', rows.join('\n'))

const signatures = []
for (const file of api) {
  const name = basename(file, '.java')
  const items = methods.get(file)
  assert(items?.length, name)
  signatures.push('## ' + name, '', link(file, java(file).match(/package\s+([\w.]+);/)[1]), '', '```java', ...items, '```', '')
}
render('api-limits', signatures.join('\n').trim())
if (process.argv[2]) {
  writeFileSync(snapshot, JSON.stringify({version, ...inventory}, null, 2) + '\n')
} else {
  for (const [file, content] of outputs) if (read(file) !== content) writeFileSync(file, content)
}
