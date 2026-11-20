plugins {
    id("space.kscience.gradle.mpp")
    `maven-publish`
}

kscience {
    jvm()
    js()

    useCoroutines()

    commonMain {
        api(projects.mapsKtChartsCore)
        api(libs.plotly.kt.core)
    }

    commonTest {
        implementation(spclibs.kotlinx.coroutines.test)
    }
}

readme {
    description = "VisionForge Plotly adapter for maps-kt charts"
    maturity = space.kscience.gradle.Maturity.DEVELOPMENT
}

kotlin.sourceSets.named("jvmTest") {
    kotlin.srcDir(rootProject.file("benchmarks/src/jvmTest/kotlin"))
}
apply(from = rootProject.file("gradle/chart-benchmarks.gradle.kts"))
