import { archive, starter } from '../../scripts/project-zips.mjs'

export function GET() {
  return archive('hello-cloud', starter())
}
