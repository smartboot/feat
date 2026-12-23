// Run from pages/. Extract declarations only, leaving editorial guidance intact.
import { globSync, readFileSync, writeFileSync } from 'node:fs'
import assert from 'node:assert/strict'

const code = s => '`' + s.replaceAll('|', '&#124;') + '`'
const root = module => '../feat-' + module + '/src/main/java/tech/smartboot/feat/'
const read = path => readFileSync(path, 'utf8').replaceAll('\r\n', '\n')
const java = path => read(path).replace(/\/\*[\s\S]*?\*\/|^\s*\/\/.*$/gm, '')
const link = (path, label) => '[' + label + '](https://github.com/smartboot/feat/blob/master/' + path.slice(3) + ')'
const aot = root('cloud-aot') + 'cloud/'
const files = pattern => globSync(pattern, { cwd: aot }).sort().map(file => aot + file)
const outputs = new Map()
function render(name, body) {
  const file = 'src/content/docs/reference/' + name + '.mdx'
  const source = read(file)
  const start = '{/* generated:start */}'
  const end = '{/* generated:end */}'
  assert(source.includes(start) && source.includes(end), file)
  outputs.set(file, source.split(start)[0] + start + '\n\n' + body + '\n\n' + end + source.split(end)[1])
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

const config = new Map()
for (const file of files('**/*.java')) {
  const source = java(file)
  for (const [, path] of source.matchAll(/(?:JSONPath\.eval\(\s*config\s*,|getFeatYamlValue\()\s*"\$\.([^"]+)"\s*\)/g)) {
    const key = path.replace(/\['([^']+)'\]/g, '.$1')
    if (!config.has(key)) config.set(key, new Set())
    config.get(key).add(link(file, file.split('/').pop().slice(0,-5)))
  }
}
const server = root('core') + 'core/server/ServerOptions.java'
const fields = [...java(server).matchAll(/private\s+(int|String)\s+(\w+)\s*=\s*([^;]+);/g)]
assert(fields.some(m => m[2] === 'port') && config.has('feat.mybatis.path') && config.has('server.session.store-type'))
const rows = ['## 服务端字段', '', link(server, 'ServerOptions') + ' 中由 Cloud 按字段名读取的 int 和 String 初值。', '',
  '| YAML 路径 | 类型 | Java 初值 |','|---|---|---|']
for (const [, type, name, value] of fields) rows.push('| ' + code('server.' + name) + ' | ' + type + ' | ' + code(value) + ' |')
rows.push('', '## 处理器显式读取的键', '', '包含配置块以及叶子字段。点击读取类查看配置如何生效。', '',
  '| YAML 路径 | 读取位置 |', '|---|---|')
for (const key of [...config.keys()].sort()) rows.push('| ' + code(key) + ' | ' + [...config.get(key)].join('、') + ' |')
render('configuration', rows.join('\n'))

const signatures = []
for (const [module, path, names] of [
  ['core', 'core/server/HttpResponse', ['setHttpStatus','setHeader']],
  ['core', 'core/server/HttpRequest', ['getHeader']],
  ['core', 'core/client/HttpClient', ['rest','post']],
  ['ai', 'ai/chat/ChatModel', ['chat','chatStream']],
]) {
  const file = root(module) + path + '.java'
  const source = java(file)
  signatures.push('## ' + path.split('/').pop(), '', link(file, source.match(/package\s+([\w.]+);/)[1]), '', '```java')
  for (const name of names) {
    const methods = [...source.matchAll(/^\s*(?:(?:public|default)\s+)?([\w<>]+)\s+(\w+)\(([^()]*)\)\s*[;{]/gm)]
      .filter(m => m[2] === name && m[1] !== 'return')
    assert(methods.length, file + ': ' + name)
    for (const [, type, method, args] of methods) signatures.push(type + ' ' + method + '(' + args.replace(/\s+/g,' ') + ');')
  }
  signatures.push('```', '')
}
render('api-limits', signatures.join('\n').trim())
for (const [file, content] of outputs) {
  if (read(file) !== content) writeFileSync(file, content)
}
