#!/bin/bash
# Runner-side preparation for building Spring Framework 5.1.x on GitHub Actions.
# Upstream has no GitHub Actions CI (it built on Bamboo, build.spring.io), so this
# script reproduces the environment that build had. It only rewrites files on the
# runner's checkout; nothing here is a test or source change.
set -euo pipefail
set -x

M2="${HOME}/.m2/repository"
mkdir -p "$M2"

# ---------------------------------------------------------------------------
# 1. repo.spring.io/plugins-release and libs-release are private now (HTTP 401).
#    The root buildscript needs io.spring.gradle:propdeps-plugin:0.0.9.RELEASE,
#    which only ever lived there: build it from the spring-attic source tag and
#    install it into the local Maven repository. Its own build applies
#    com.jfrog.artifactory (publish-only, resolvable only from repo.spring.io),
#    so drop those two lines; the `maven` plugin still provides `install`.
# ---------------------------------------------------------------------------
rm -rf /tmp/propdeps
git clone --depth 1 --branch v0.0.9 https://github.com/spring-attic/propdeps-plugin /tmp/propdeps
sed -i '/com\.jfrog\.artifactory/d' /tmp/propdeps/build.gradle
sed -i '/artifactory\.gradle/d' /tmp/propdeps/build.gradle
if grep -n "jfrog\|artifactory" /tmp/propdeps/build.gradle; then
  echo "FATAL: artifactory wiring still present in propdeps build"; exit 1
fi
(
  cd /tmp/propdeps
  chmod +x gradlew
  ./gradlew install --no-daemon --console=plain --stacktrace -Dmaven.repo.local="$M2"
)
ls -la "$M2/io/spring/gradle/propdeps-plugin/0.0.9.RELEASE/"

# ---------------------------------------------------------------------------
# 2. Repoint the dead repo.spring.io repositories.
#    plugins-release -> local repo + Gradle Plugin Portal + Central
#    libs-release    -> Central + Red Hat GA (spring-tx's optional
#                       com.ibm.websphere:uow:6.0.2.17 is only there).
# ---------------------------------------------------------------------------
grep -n "repo.spring.io" build.gradle gradle/docs.gradle
sed -i "/repo\.spring\.io\/plugins-release/c\\	mavenLocal(); maven { url \"file://$M2\" }; maven { url \"https://plugins.gradle.org/m2/\" }; mavenCentral()" build.gradle gradle/docs.gradle
sed -i "/repo\.spring\.io\/libs-release/c\\	mavenCentral(); maven { url \"https://maven.repository.redhat.com/ga/\" }; maven { url \"file://$M2\" }" build.gradle
if grep -n "repo\.spring\.io" build.gradle gradle/docs.gradle; then
  echo "FATAL: repo.spring.io still referenced"; exit 1
fi

# ---------------------------------------------------------------------------
# 3. Reproducibility: META-INF/notice.txt is expanded with the BUILD year
#    (new Date().format("yyyy")). The 5.1.2.RELEASE jar was built in 2018.
# ---------------------------------------------------------------------------
sed -i 's/expand(copyright: new Date().format("yyyy")/expand(copyright: "2018"/' build.gradle
grep -n 'expand(copyright: "2018"' build.gradle

# ---------------------------------------------------------------------------
# 4. Gradle init script:
#    - Checkstyle is a style gate, not a test: disable it.
#    - Gradle 4.10 prints nothing per test on success: log failures in full and
#      print a TEST SUMMARY line per test task.
#    - SEAL_TEST_FILTER (the workflow's test-filter input) narrows test tasks to
#      the named classes; a module with no match is not a failure.
#    - spring-beans: put a DocumentBuilderFactory provider (xercesImpl) on the
#      test runtime so ServiceLoaderTests' assumeTrue holds instead of skipping.
# ---------------------------------------------------------------------------
mkdir -p "$HOME/.gradle/init.d"
cat > "$HOME/.gradle/init.d/seal.gradle" <<'INIT'
allprojects {
    tasks.withType(Checkstyle) { enabled = false }
    tasks.withType(Test) {
        testLogging {
            events "failed"
            exceptionFormat "full"
        }
        def sealFilter = (System.getenv("SEAL_TEST_FILTER") ?: "").trim()
        if (sealFilter) {
            filter {
                failOnNoMatchingTests = false
                sealFilter.split(/[\s,]+/).each { includeTestsMatching it }
            }
        }
        afterSuite { d, r ->
            if (d.parent == null) {
                println "TEST SUMMARY [${project.path}:${name}]: ${r.testCount} tests, ${r.successfulTestCount} passed, ${r.failedTestCount} failed, ${r.skippedTestCount} skipped"
            }
        }
    }
    if (path == ':spring-beans') {
        afterEvaluate {
            dependencies {
                testRuntimeOnly('xerces:xercesImpl:2.12.2')
            }
        }
    }
}
INIT
cat "$HOME/.gradle/init.d/seal.gradle"
