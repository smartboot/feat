import { englishTopics } from '../scripts/ai-docs-en.mjs'
import { GET as renderText } from './ai-docs.js'
export function getStaticPaths() {
  return englishTopics.map(({ slug }) => ({ params: { slug } }))
}
export const GET = renderText
