plugins {
    kotlin("jvm") version "2.2.20"
}

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(17)
}

sourceSets {
    test {
        kotlin.srcDir("../common/src/main/kotlin")
    }
}

dependencies {
    implementation("org.jetbrains.lets-plot:lets-plot-kotlin-jvm:4.15.0")

    testImplementation(kotlin("test-junit"))
    testImplementation("junit:junit:4.13.2")

    testRuntimeOnly("org.jetbrains.lets-plot:lets-plot-swing:4.11.0")
    testRuntimeOnly("org.jetbrains.lets-plot:platf-batik:4.11.0")
    testRuntimeOnly("org.slf4j:slf4j-simple:2.0.17")
}

tasks.test {
    useJUnit()
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
