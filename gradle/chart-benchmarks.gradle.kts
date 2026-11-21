import org.gradle.api.tasks.testing.Test
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.security.MessageDigest

val normalTests = tasks.named<Test>("jvmTest")
val forks = providers.gradleProperty("chartBenchmarkForks").orElse("5").get().toInt()
require(forks > 0) { "chartBenchmarkForks must be positive" }
val pairFile = providers.gradleProperty("chartBenchmarkPair")
val paired = pairFile.isPresent && providers.gradleProperty("chartBenchmarkPairModule").orNull == project.name
val pair = if (paired) JsonSlurper().parse(file(pairFile.get())) as Map<*, *> else emptyMap<Any, Any>()
if (paired) require(!providers.gradleProperty("chartProfile").isPresent) { "Profile runs must be separate from paired timings" }

val runs = (1..forks).map { run ->
    tasks.register<Test>("chartBenchmarkRun$run") {
        if (paired) {
            val pairIndex = (run - 1) / 2 + 1
            val baselineFirst = pairIndex % 2 == 1
            val baseline = (run % 2 == 1) == baselineFirst
            val variant = if (baseline) "baseline" else "candidate"
            val root = file(pair[variant].toString())
            val manifest = JsonSlurper().parse(root.resolve("${project.name}/manifest.json")) as Map<*, *>
            val harnessRoot = file(pair["harness"]?.toString() ?: root.absolutePath)
            val harness = JsonSlurper().parse(harnessRoot.resolve("${project.name}/manifest.json")) as Map<*, *>
            val originalTests = manifest["testClassesDirs"] as List<*>
            testClassesDirs = files(harness["testClassesDirs"])
            classpath = files(harness["testClassesDirs"], (manifest["classpath"] as List<*>).filterNot { it in originalTests })
            executable = manifest["javaExecutable"].toString()
            doFirst {
                println("CHART_VARIANT,$run,$pairIndex,$variant,${manifest["revision"]},${project.name}")
            }
        } else {
            testClassesDirs = normalTests.get().testClassesDirs
            classpath = normalTests.get().classpath
        }
        systemProperty("charts.benchmark", "true")
        providers.gradleProperty("chartBenchmarkCases").orNull?.let { systemProperty("charts.benchmark.scenarios", it) }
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

tasks.register("chartBenchmarkSnapshot") {
    dependsOn("jvmTestClasses", "jvmJar")
    dependsOn(normalTests.map { it.testClassesDirs }, normalTests.map { it.classpath })
    doLast {
        val target = file(providers.gradleProperty("chartSnapshotDir").get()).resolve(project.name)
        require(!target.exists()) { "Snapshot already exists: $target" }
        target.mkdirs()
        val localRoot = rootProject.projectDir.canonicalFile.toPath()
        val copied = linkedMapOf<File, File>()
        fun freeze(source: File): File = copied.getOrPut(source.canonicalFile) {
            if (!source.canonicalFile.toPath().startsWith(localRoot)) source else {
                val suffix = if (source.isFile && source.extension.isNotEmpty()) ".${source.extension}" else ""
                val destination = target.resolve("entry-${copied.size}$suffix")
                if (source.isDirectory) source.copyRecursively(destination)
                else source.copyTo(destination)
                destination
            }
        }
        val test = normalTests.get()
        val testDirectories = test.testClassesDirs.files.filter(File::exists).map(::freeze)
        val runtime = test.classpath.files.filter(File::exists).map(::freeze)
        val sources = (project.fileTree("src/jvmTest/kotlin") {
            include("**/*PipelinePerformanceTest.kt", "**/*PerformanceTest.kt")
        }.files + rootProject.fileTree("benchmarks/src/jvmTest/kotlin") { include("**/*.kt") }.files)
            .sortedBy { it.relativeTo(rootProject.projectDir).invariantSeparatorsPath }
        val hashes = sources.associate { source ->
            source.relativeTo(rootProject.projectDir).invariantSeparatorsPath to
                MessageDigest.getInstance("SHA-256").digest(source.readBytes()).joinToString("") { "%02x".format(it) }
        }
        val manifest = mapOf(
            "module" to project.path,
            "revision" to providers.gradleProperty("chartSnapshotRevision").get(),
            "javaExecutable" to test.javaLauncher.get().executablePath.asFile.absolutePath,
            "testClassesDirs" to testDirectories.map { it.absolutePath },
            "classpath" to runtime.map { it.absolutePath },
            "sources" to hashes,
        )
        target.resolve("manifest.json").writeText(JsonOutput.prettyPrint(JsonOutput.toJson(manifest)))
        println("CHART_SNAPSHOT,${target.absolutePath}")
    }
}
