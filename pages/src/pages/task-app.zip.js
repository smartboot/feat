import { archive, taskProject } from '../../scripts/project-zips.mjs'

export function GET() {
  return archive('task-app', taskProject())
}
