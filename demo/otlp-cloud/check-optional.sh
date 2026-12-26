#!/usr/bin/env bash
set -euo pipefail
MVN=${MVN:-mvn}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/src/main/java/probe" "$work/src/main/resources"
cat > "$work/pom.xml" <<'POM'
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>
    <groupId>probe</groupId><artifactId>without-otlp</artifactId><version>1</version>
    <properties><maven.compiler.source>8</maven.compiler.source><maven.compiler.target>8</maven.compiler.target></properties>
    <dependencies>
        <dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-cloud</artifactId><version>2.5.0</version></dependency>
        <dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-cloud-starter</artifactId><version>2.5.0</version><scope>provided</scope></dependency>
    </dependencies>
</project>
POM
cat > "$work/src/main/java/probe/ProbeController.java" <<'JAVA'
package probe;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
@Controller
public class ProbeController {
    @RequestMapping("/probe")
    public String probe() { return "ok"; }
}
JAVA
cat > "$work/src/main/resources/feat.yml" <<'YAML'
feat:
  observability:
    otlp:
      enabled: false
YAML
"$MVN" -B -f "$work/pom.xml" clean compile
if grep -R -q -E 'OtlpRuntime|io\.opentelemetry' "$work/target/generated-sources/annotations"; then
    echo "OTLP reference generated without Starter" >&2
    exit 1
fi
sed -i 's/enabled: false/enabled: true/' "$work/src/main/resources/feat.yml"
if "$MVN" -B -f "$work/pom.xml" clean compile > "$work/expected-error.log" 2>&1; then
    echo "Expected an error when OTLP is enabled without its Starter" >&2
    exit 1
fi
grep -q 'requires feat-otlp-starter' "$work/expected-error.log"
echo 'Optional Starter: disabled compiles with no OTLP code; enabled without Starter is rejected.'
