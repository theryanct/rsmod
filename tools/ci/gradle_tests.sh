#!/usr/bin/env bash
# gradle_tests.sh <gradle args...>: the RS Mod setup (`install`) and in-game tests in ONE Gradle call, after the action
# rsmod-install with `with_tests: 'true'`. Gradle starts and configures once, and compiles the tests next to the setup.
# No test starts before the setup is done. A network failure is retried as in gradle_retry.sh, but only as long as no test
# has started: a red test is never run again to see whether it passes.
set -u
[ "${RSMOD_INSTALL_WITH_TESTS:-}" = 1 ] || { echo "::error::gradle_tests.sh needs the action rsmod-install with with_tests"; exit 2; }
# The setup copies the logging settings into the server's resources, but in one call those are packed for the tests before that.
# Without them every test prints each debug line into its report: InterruptionTest's had 220 MB instead of 42 (2026-12-20).
logs=server/logging/src/main/resources
[ -f $logs/logback.xml ] || cp $logs/logback.novice.xml $logs/logback.xml || { echo "::error::no logging settings for the tests"; exit 2; }
mkdir -p .data
started="$PWD/.data/tests-started"
rm -f "$started"
cat > .data/with-tests.init.gradle <<EOF
allprojects { tasks.withType(Test).configureEach {
    dependsOn ':install'
    doFirst { new File('$started').createNewFile() }
} }
EOF
NO_RETRY_AFTER="$started" exec bash tools/ci/gradle_retry.sh -I .data/with-tests.init.gradle install "$@"
