plugins {
    kotlin("jvm") version "2.2.20"
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation("org.jetbrains.kotlinx:kandy-lets-plot:0.8.3")
    testImplementation("org.jetbrains.lets-plot:lets-plot-kotlin-jvm:4.11.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.2.20")
    testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(17)
}

sourceSets {
    test {
        kotlin.srcDir("../common/src/main/kotlin")
    }
}

tasks.test {
    useJUnit()
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
