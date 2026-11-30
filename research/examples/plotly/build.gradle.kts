plugins {
    kotlin("jvm") version "2.2.20"
}

repositories {
    mavenCentral()
    maven("https://repo.kotlin.link")
}

kotlin {
    jvmToolchain(17)
    sourceSets.test {
        kotlin.srcDir("../common/src/main/kotlin")
    }
}

dependencies {
    testImplementation("space.kscience:plotly-kt-core:0.5.0")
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
