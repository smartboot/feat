import { readFileSync } from 'node:fs'
import { strToU8, zipSync } from 'fflate'

const java = 'src/main/java/com/example/tasks/'
const resources = ['feat.yml', 'mybatis/mybatis-config.xml', 'mybatis/ddl/schema.sql']
const read = path => readFileSync(path, 'utf8').replaceAll('\r\n', '\n')

export function archive(name, files) {
  const entries = Object.fromEntries(Object.entries(files).map(([path, content]) =>
    [name + '/' + path, strToU8(content)]))
  return new Response(zipSync(entries, { mtime: new Date(2020, 0, 1) }), {
    headers: { 'Content-Type': 'application/zip', 'Content-Disposition': 'attachment; filename="' + name + '.zip"' }
  })
}

// Match by file title or Maven artifact, never by position in a lesson.
function lesson(route) {
  const source = read('src/content/docs/' + route + '.mdx')
  const blocks = [...source.matchAll(/^```([^\n]*)\n([\s\S]*?)^\x60{3}$/gm)]
  return key => {
    const matches = blocks.filter(([, header, body]) =>
      header.includes('title="' + key + '"') ||
      (header === 'xml' && body.includes('<artifactId>' + key + '</artifactId>')))
    if (matches.length !== 1) throw Error(route + ': missing or ambiguous example ' + key)
    return matches[0][2]
  }
}

export function starter() {
  const get = lesson('cloud/index')
  return { 'pom.xml': get('pom.xml'), [java + 'Bootstrap.java']: get('Bootstrap.java') }
}

function taskPom(pom, database, test) {
  const shade = lesson('cloud/deployment')('pom.xml')
  const plugin = shade.match(/<plugin>[\s\S]*?<\/plugin>/g)
  const finalName = shade.match(/<finalName>[^<]+<\/finalName>/g)
  if (plugin?.length !== 1 || finalName?.length !== 1) throw Error('Check Cloud Shade configuration')
  const indent = (s, n) => s.trim().replace(/^./gm, ch => ' '.repeat(n) + ch)
  function insertBefore(tag, fragment) {
    const parts = pom.split(tag)
    if (parts.length !== 2) throw Error('Expected exactly one ' + tag)
    pom = parts[0] + fragment + '\n' + tag + parts[1]
  }
  insertBefore('  </dependencies>', indent(database('pom.xml') + test('junit-jupiter'), 4))
  insertBefore('    <plugins>', indent(finalName[0], 4))
  insertBefore('    </plugins>', indent(test('maven-surefire-plugin'), 6) + '\n' +
    indent(plugin[0].replace(/^        /gm, ''), 6))
  return pom.replace('<artifactId>hello-cloud</artifactId>', '<artifactId>task-app</artifactId>')
}

export function taskProject() {
  const files = starter()
  const first = lesson('building/first-business-application')
  const database = lesson('cloud/mybatis')
  const test = lesson('practices/testing')
  files['pom.xml'] = taskPom(files['pom.xml'], database, test)
  for (const path of ['model/Task.java', 'controller/TaskController.java']) files[java + path] = first(path)
  for (const path of ['mapper/TaskMapper.java', 'service/TaskService.java']) files[java + path] = database(path)
  for (const path of resources) files['src/main/resources/' + path] = database(path.split('/').pop())
  for (const path of ['CloudApiTest.java', 'TaskApiTest.java']) files['src/test/java/' + path] = test(path)
  files['README.md'] = read('examples/task-api/README.md')
  return files
}

export function authProject() {
  // Do not publish local H2 databases, credentials, caches or build output.
  const paths = ['pom.xml', 'README.md', 'verify.py',
    ...['Bootstrap.java', 'TaskController.java', 'model/Login.java', 'model/Task.java',
      'mapper/TaskMapper.java'].map(path => java + path),
    ...resources.map(path => 'src/main/resources/' + path)]
  return Object.fromEntries(paths.map(path => [path, read('examples/task-app/' + path)]))
}
