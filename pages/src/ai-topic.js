import { topics } from '../scripts/ai-docs.mjs'
import { GET as renderText } from './ai-docs.js'

export function getStaticPaths() {
  return topics.map(({ slug }) => ({ params: { slug } }))
}

export const GET = renderText
