plugins {
    id("space.kscience.gradle.mpp")
    `maven-publish`
}

kscience {
    jvm()
    js()
    wasmJs()

    useCoroutines()

    commonMain {
        api(spclibs.kotlinx.datetime)
    }

    commonTest {
        implementation(spclibs.kotlinx.coroutines.test)
    }
}

readme {
    description = "Backend-neutral Kotlin Multiplatform chart model and data pipeline"
    maturity = space.kscience.gradle.Maturity.DEVELOPMENT
}

kotlin.sourceSets.named("jvmTest") {
    kotlin.srcDir(rootProject.file("benchmarks/src/jvmTest/kotlin"))
}
apply(from = rootProject.file("gradle/chart-benchmarks.gradle.kts"))
