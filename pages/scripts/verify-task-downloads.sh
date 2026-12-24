#!/usr/bin/env bash
# From pages/ after the site build. Only run the packaged projects.
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
for project in task-app task-app-auth; do
  grep -q "href=\"/feat/$project.zip\"" dist/building/index.html
  unzip -q "dist/$project.zip" -d "$work"
  test -s "$work/$project/README.md"
  test -s "$work/$project/pom.xml"
done
grep -q 'href="/feat/task-app.zip"' dist/cloud/deployment/index.html
grep -q 'href="/feat/task-app-auth.zip"' dist/building/task-app/index.html
python3 scripts/verify-cloud.py --download "$work/task-app"
(cd "$work/task-app-auth" && python3 verify.py)
