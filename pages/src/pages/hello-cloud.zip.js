import { readFileSync } from 'node:fs'
import { strToU8, zipSync } from 'fflate'

// Keep literal fences in MDX so the same files are available in llms-full.txt.
export function GET() {
  const guide = readFileSync('src/content/docs/cloud/index.mdx', 'utf8').replaceAll('\r\n', '\n')
  const files = {}
  for (const path of ['pom.xml', 'src/main/java/com/example/tasks/Bootstrap.java']) {
    const marker = 'title="' + path.split('/').pop() + '"\n'
    const parts = guide.split(marker)
    if (parts.length !== 2 || !parts[1].includes('\n```')) throw Error('Missing or ambiguous example: ' + path)
    files['hello-cloud/' + path] = strToU8(parts[1].split('\n```')[0] + '\n')
  }
  return new Response(zipSync(files, { mtime: new Date(2020, 0, 1) }), {
    headers: { 'Content-Type': 'application/zip' }
  })
}
