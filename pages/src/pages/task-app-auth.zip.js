import { archive, authProject } from '../../scripts/project-zips.mjs'

export function GET() {
  return archive('task-app-auth', authProject())
}
