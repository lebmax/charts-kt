plugins {
    kotlin("jvm") version "2.2.20"
}

repositories {
    mavenCentral()
    google()
    maven("https://repo.kotlin.link")
}

kotlin {
    jvmToolchain(17)
    sourceSets.test {
        kotlin.srcDir("../common/src/main/kotlin")
    }
}

dependencies {
    testImplementation("space.kscience:maps-kt-charts-plotly:0.4.0-dev-8-standalone")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
