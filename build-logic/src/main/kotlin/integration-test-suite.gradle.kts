@file:Suppress("UnstableApiUsage")

val catalogs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val junitVersion by lazy { catalogs.findVersion("junit").get().requiredVersion }

plugins {
    `jvm-test-suite`
}

testing.suites {
    val integration by registering(JvmTestSuite::class) {
        useJUnitJupiter(junitVersion)
        targets.all {
            dependencies {
                implementation(project())
                implementation(project(":api:testing"))
            }
            testTask.configure {
                workingDir = rootDir
                systemProperty("junit.jupiter.extensions.autodetection.enabled", true)
                systemProperty("junit.jupiter.execution.parallel.enabled", true)
                // same_thread (was concurrent): methods of classes without @Execution(SAME_THREAD) ran
                // in parallel and shared process-wide objects (hook registries, resolvers, the NOOP
                // detector), giving intermittent failures (b95: HunterNotedGatheringTest,
                // PlayerTeleportTest). The game itself runs on one thread, so tests do too.
                systemProperty("junit.jupiter.execution.parallel.mode.default", "same_thread")
                systemProperty("junit.jupiter.execution.parallel.mode.classes.default", "same_thread")
                // PROBE ONLY (rsmod-backlog #1233): random class order, fixed seed.
                systemProperty("junit.jupiter.testclass.order.default", "org.junit.jupiter.api.ClassOrderer\$Random")
                systemProperty("junit.jupiter.execution.order.random.seed", "1233")
                // Script-error recovery rethrows varbit overflows here so they fail the test (live
                // logs a loud SCRIPT_ERROR and recovers). See VarBitOverflowException.
                systemProperty("rsmod.strictScriptErrors", "true")
                // A hung test fails with its stack instead of stalling a CI shard for an hour
                // (same thread: SEPARATE_THREAD gave every test its own ThreadLocal collision map -> OOM, b125).
                systemProperty("junit.jupiter.execution.timeout.default", "5 m")
                // CI sharding (tools/ci/integ_shard.sh): INTEG_EXCLUDE=pattern,pattern skips test
                // classes another shard runs (Gradle's --tests can only include).
                System.getenv("INTEG_EXCLUDE")
                    ?.split(',')
                    ?.map(String::trim)
                    ?.filter(String::isNotEmpty)
                    ?.forEach { filter.excludeTestsMatching(it) }
                filter.isFailOnNoMatchingTests = false
                // INTEG_FRESH=1 (the scheduled nightly-ci): really run, never reuse a cached or
                // up-to-date result. The nightly exists to rerun main; from 2026-12-01 it only
                // replayed b138's cached results.
                if (System.getenv("INTEG_FRESH") == "1") {
                    outputs.upToDateWhen { false }
                    outputs.doNotCacheIf("INTEG_FRESH=1 (scheduled rerun)") { true }
                }
                // CI logs show each failure's message + stack (was only "X > name FAILED").
                testLogging {
                    events(org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED)
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
            }
        }
    }
}
