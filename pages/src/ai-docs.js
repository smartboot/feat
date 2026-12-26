import { getCollection } from 'astro:content'
import { englishExportsFor } from '../scripts/ai-docs-en.mjs'
import { exportsFor } from '../scripts/ai-docs.mjs'

export async function GET({ url, params }) {
  const docs = await getCollection('docs', entry => !entry.data.draft)
  const name = params.slug ? '_llms-txt/' + params.slug + '.txt' : url.pathname.split('/').pop()
  const content = (url.pathname.includes('/en/') ? englishExportsFor : exportsFor)(docs, name)
  return new Response(content, { headers: { 'Content-Type': 'text/plain; charset=utf-8' } })
}
