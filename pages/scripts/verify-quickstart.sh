#!/usr/bin/env bash
# Run from pages/ after the Astro build, with a free port 8080.
set -euo pipefail
archive=dist/hello-cloud.zip
grep -q 'href="/feat/hello-cloud.zip"' dist/cloud/index.html
grep -q 'id="3-运行应用"' dist/cloud/index.html
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
unzip -q "$archive" -d "$work"
cd "$work/hello-cloud"
test -f pom.xml
test -f src/main/java/com/example/tasks/Bootstrap.java
test "$(find . -type f | wc -l)" -eq 2
setsid mvn clean compile exec:exec >"$work/start.log" 2>&1 &
pid=$!
trap 'kill -- "-$pid" 2>/dev/null || true; wait "$pid" || true; rm -rf "$work"' EXIT
for i in {1..120}; do
  kill -0 "$pid" 2>/dev/null || break
  if status=$(curl -s --max-time 2 -o "$work/body" -w '%{http_code}' http://localhost:8080/hello); then
    if [[ "$status" == 200 ]] && cmp -s "$work/body" <(printf 'hello Feat Cloud'); then
      echo "GET /hello → 200 · hello Feat Cloud"
      exit 0
    fi
    echo "Unexpected HTTP $status"
    cat "$work/body"
    break
  fi
  sleep 1
done
cat "$work/start.log"
exit 1
