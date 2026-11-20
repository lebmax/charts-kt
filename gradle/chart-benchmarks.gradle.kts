import org.gradle.api.tasks.testing.Test
val normalTests = tasks.named<Test>("jvmTest")
val forks = providers.gradleProperty("chartBenchmarkForks").orElse("5").get().toInt()
require(forks > 0) { "chartBenchmarkForks must be positive" }
val runs = (1..forks).map { run ->
    tasks.register<Test>("chartBenchmarkRun$run") {
        testClassesDirs = normalTests.get().testClassesDirs
        classpath = normalTests.get().classpath
        systemProperty("charts.benchmark", "true")
        if (providers.gradleProperty("chartProfile").isPresent) {
            val recording = layout.buildDirectory.file("reports/chart-benchmarks/$name.jfr").get().asFile
            doFirst { recording.parentFile.mkdirs() }
            systemProperty("charts.profile", "true")
            jvmArgs("-XX:StartFlightRecording=filename=${recording.absolutePath},settings=profile,dumponexit=true")
        }
        systemProperty("java.awt.headless", "true")
        filter.includeTestsMatching("*PipelinePerformanceTest")
        testLogging.showStandardStreams = true
        outputs.upToDateWhen { false }
        maxHeapSize = "1g"
    }
}
tasks.register("chartBenchmark") { dependsOn(runs) }
