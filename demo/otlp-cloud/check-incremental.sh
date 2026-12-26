#!/usr/bin/env bash
# Real Maven builds and JVM/HTTP checks against installed Feat modules, without
# cleaning between Java edits. Run with both JDK 8 and JDK 21.
set -euo pipefail
MVN=${MVN:-mvn}
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}java
COMPILER_VERSION=${COMPILER_VERSION:-3.10.1}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
mkdir -p src/main/java/probe src/main/resources
cat > pom.xml <<POM
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>
    <groupId>probe</groupId><artifactId>incremental-aot</artifactId><version>1</version>
    <properties>
        <maven.compiler.source>8</maven.compiler.source><maven.compiler.target>8</maven.compiler.target>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
    </properties>
    <dependencies>
        <dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-cloud</artifactId><version>2.5.0</version></dependency>
        <dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-cloud-starter</artifactId><version>2.5.0</version><scope>provided</scope></dependency>
        <dependency><groupId>tech.smartboot.feat</groupId><artifactId>feat-otlp-starter</artifactId><version>2.5.0</version></dependency>
    </dependencies>
    <build><plugins><plugin>
        <artifactId>maven-compiler-plugin</artifactId><version>$COMPILER_VERSION</version>
        <configuration>
            <fileExtensions>
                <fileExtension>class</fileExtension><fileExtension>jar</fileExtension>
                <fileExtension>yml</fileExtension><fileExtension>yaml</fileExtension>
            </fileExtensions>
        </configuration>
    </plugin></plugins></build>
</project>
POM
cat > src/main/java/probe/Probe.java <<'JAVA'
package probe;

import tech.smartboot.feat.cloud.CloudService;
import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.core.server.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ServiceLoader;
import java.util.Scanner;

public class Probe {
    public static void main(String[] args) throws Exception {
        int providers = 0;
        for (CloudService service : ServiceLoader.load(CloudService.class)) {
            if (service.getClass().getProtectionDomain().getCodeSource().getLocation()
                    .equals(Probe.class.getProtectionDomain().getCodeSource().getLocation())) providers++;
        }
        if (providers != Integer.parseInt(args[0])) {
            throw new AssertionError("Unexpected providers: " + providers);
        }
        if (args.length == 1) return;
        int port;
        try (ServerSocket socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
        HttpServer server = FeatCloud.cloudServer(opts -> opts.threadNum(2)).listen(port);
        try {
            for (int i = 1; i < args.length; i += 3) {
                HttpURLConnection conn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + args[i]).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                try {
                    int code = conn.getResponseCode();
                    if (code != Integer.parseInt(args[i + 1])) throw new AssertionError(args[i] + ": status " + code);
                    if (code == 200) {
                        try (Scanner scanner = new Scanner(conn.getInputStream(), StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
                            String body = scanner.hasNext() ? scanner.next() : "";
                            if (!body.equals(args[i + 2])) throw new AssertionError(args[i] + ": " + body + " != " + args[i + 2]);
                        }
                    }
                } finally { conn.disconnect(); }
            }
        } finally { server.shutdown(); }
    }
}
JAVA
cat > src/main/java/probe/MessageBean.java <<'JAVA'
package probe;
import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.annotation.Value;
@Bean
public class MessageBean {
    @Value("${app.message}") private String message;
    public void setMessage(String message) { this.message = message; }
    public String message() { return message; }
}
JAVA
cat > src/main/java/probe/Payload.java <<'JAVA'
package probe;
public class Payload {
    private final String name;
    public Payload(String name) { this.name = name; }
    public String getName() { return name; }
}
JAVA
cat > src/main/java/probe/MainController.java <<'JAVA'
package probe;
import tech.smartboot.feat.cloud.annotation.*;
@Controller
public class MainController {
    @Autowired private MessageBean messageBean;
    public void setMessageBean(MessageBean bean) { this.messageBean = bean; }
    @RequestMapping("/hello")
    public Payload hello() { return new Payload(messageBean.message()); }
}
JAVA
cat > src/main/java/probe/RemovedController.java <<'JAVA'
package probe;
import tech.smartboot.feat.cloud.annotation.*;
@Controller
public class RemovedController {
    @RequestMapping("/removed")
    public String old() { return "old"; }
}
JAVA
cat > src/main/resources/feat.yml <<'YAML'
app:
  message: default
feat:
  observability:
    otlp:
      enabled: false
YAML
cat > src/main/resources/feat-prod.yml <<'YAML'
app:
  message: prod
feat:
  observability:
    otlp:
      enabled: true
YAML
compile() {
    echo "=== $1 ==="
    shift
    "$MVN" -B "$@" compile > compile.log 2>&1 || { cat compile.log; exit 1; }
    grep -E 'Compiling |Nothing to compile|Total time:|BUILD SUCCESS' compile.log
}
compile_yaml() {
    if [[ "$COMPILER_VERSION" == 3.10.1 ]]; then
        compile "$1"
    else
        compile "$1 (clean required with compiler $COMPILER_VERSION)" clean
    fi
}
run() {
    local profile=$1
    shift
    "$JAVA" -Dfeat.profiles.active="$profile" -Dotel.traces.exporter=none -Dotel.metrics.exporter=none \
        -cp "target/classes:$(cat cp.txt)" probe.Probe "$@" > runtime.log 2>&1 || { cat runtime.log; exit 1; }
}
gen=target/generated-sources/annotations
spi=target/classes/META-INF/services/tech.smartboot.feat.cloud.CloudService
assert_no_match() {
    if "$@"; then echo "Unexpected match: $*" >&2; exit 1; fi
}
assert_count() {
    test "$(find "$gen" -name 'FeatApplication*.java' | wc -l)" -eq "$1"
    test "$(find target/classes -path "*/tech/smartboot/feat/build/*" -name 'FeatApplication*.class' ! -name '*$*' | wc -l)" -eq "$1"
    if [[ -f "$spi" ]]; then
        test "$(grep -c '^tech\.smartboot\.feat\.build\.' "$spi" || true)" -eq "$1"
    else
        test "$1" -eq 0
    fi
}
compile 'clean build' clean
"$MVN" -B dependency:build-classpath -Dmdep.outputFile=cp.txt > dependency.log 2>&1 || { cat dependency.log; exit 1; }
assert_count 2
grep -q 'OtlpRuntime' "$gen/probe/MainControllerCloudServiceProd.java"
assert_no_match grep -q 'OtlpRuntime' "$gen/probe/MainControllerCloudService.java"
run '' 2 /hello 200 '{"name":"default"}' /removed 200 old
run prod 2 /hello 200 '{"name":"prod"}'
cp "$spi" before.spi
compile 'unchanged incremental build'
grep -q 'Nothing to compile' compile.log
cmp "$spi" before.spi
# Edit a route, Bean behavior and DTO fields without cleaning.
sed -i 's@/hello@/updated@' src/main/java/probe/MainController.java
sed -i 's/return message;/return message + "-v2";/' src/main/java/probe/MessageBean.java
sed -i 's/name/title/g;s/getName/getTitle/g' src/main/java/probe/Payload.java
compile 'edited Controller, Bean and DTO'
assert_count 2
run prod 2 /hello 404 - /updated 200 '{"title":"prod-v2"}' /removed 200 old
# Add and remove controllers. Other generated files must survive cleanup.
cat > src/main/java/probe/NewController.java <<'JAVA'
package probe;
import tech.smartboot.feat.cloud.annotation.*;
@Controller
public class NewController {
    @RequestMapping("/added")
    public String added() { return "new"; }
}
JAVA
rm src/main/java/probe/RemovedController.java
cat > "$gen/probe/UnrelatedCloudService.java" <<'JAVA'
package probe;
public class UnrelatedCloudService {}
JAVA
compile 'added and removed Controllers'
# Compiler plugin 3.13 itself clears the generated-source directory before
# processing, including arbitrary manually placed files. In 3.10.1 the file
# survives Maven's cleanup and must not be deleted by Feat.
if [[ "$COMPILER_VERSION" == 3.10.1 ]]; then
    test -f "$gen/probe/UnrelatedCloudService.java"
fi
# This manually placed, uncompiled source would otherwise count as stale to Maven.
rm -f "$gen/probe/UnrelatedCloudService.java"
test -z "$(find "$gen" -name 'RemovedControllerCloudService*.java')"
test -z "$(find target/classes -name 'RemovedController*.class')"
assert_count 2
run prod 2 /removed 404 - /added 200 new /updated 200 '{"title":"prod-v2"}'
# Maven 3.10.1 may short-circuit its input-file-list check when a source
# was already considered stale, so the next invocation can reconcile
# the changed source list before subsequent no-change builds skip.
compile 'reconcile source-file additions and removals'
assert_count 2
cp "$spi" before.spi
compile 'unchanged after source-file reconciliation'
grep -q 'Nothing to compile' compile.log
cmp "$spi" before.spi
# YAML-only changes: verify whether existing compiler extension configuration
# notices copied resources, including the OTLP switch.
sed -i 's/message: prod/message: changed/;s/enabled: true/enabled: false/' src/main/resources/feat-prod.yml
if [[ "$COMPILER_VERSION" == 3.13.0 ]]; then
    # 3.13 excludes its own output directory from dependency change detection.
    compile 'YAML-only edit with 3.13 (expected to skip)'
    grep -q 'Nothing to compile' compile.log
    grep -q 'OtlpRuntime' "$gen/probe/MainControllerCloudServiceProd.java"
fi
compile_yaml 'YAML-only edit and OTLP disable'
assert_no_match grep -q 'OtlpRuntime' "$gen/probe/MainControllerCloudServiceProd.java"
run prod 2 /updated 200 '{"title":"changed-v2"}'
sed -i 's/enabled: false/enabled: true/' src/main/resources/feat-prod.yml
compile_yaml 'YAML-only OTLP enable'
grep -q 'OtlpRuntime' "$gen/probe/MainControllerCloudServiceProd.java"
run prod 2 /updated 200 '{"title":"changed-v2"}'
# An unsuccessful generation must be recoverable with the next compile.
cp src/main/resources/feat-prod.yml good.yml
printf '      logs: true\n' >> src/main/resources/feat-prod.yml
echo '=== invalid OTLP config (expected failure) ==='
yaml_args=()
if [[ "$COMPILER_VERSION" != 3.10.1 ]]; then
    yaml_args+=(clean)
fi
if "$MVN" -B "${yaml_args[@]}" compile > compile.log 2>&1; then
    echo 'Expected the unsupported logs flag to fail compilation' >&2
    exit 1
fi
grep -q 'logs is not supported yet' compile.log || { cat compile.log; exit 1; }
cp good.yml src/main/resources/feat-prod.yml
compile_yaml 'recover after a failed generation'
assert_count 2
run prod 2 /updated 200 '{"title":"changed-v2"}'
# Add a separate .yaml profile with no Java edits.
cat > src/main/resources/feat-gray.yaml <<'YAML'
app:
  message: gray
YAML
compile_yaml 'YAML-only profile addition'
assert_count 3
cp "$spi" before.spi
compile 'unchanged after YAML edits'
grep -q 'Nothing to compile' compile.log
cmp "$spi" before.spi
run gray 3 /updated 200 '{"title":"gray-v2"}'
# Standard Maven resources:resources does not remove a deleted input resource.
# Use clean for profile removal to avoid a stale copy in target/classes.
rm src/main/resources/feat-prod.yml src/main/resources/feat-gray.yaml
compile 'deleted profile (clean required)' clean
assert_count 1
test -z "$(find "$gen" -name '*CloudServiceProd.java')"
run '' 1 /updated 200 '{"title":"default-v2"}'
# Remove the last Feat annotations, leaving the ordinary JVM probe source.
rm src/main/java/probe/{MainController,NewController,MessageBean,Payload}.java
compile 'last Feat annotations removed'
test -z "$(find "$gen" -name '*CloudService*.java' -o -name 'FeatDefaultMcpServerAptLoader*.java')"
assert_count 0
run '' 0
echo 'Incremental compilation and runtime checks passed.'
