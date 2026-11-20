plugins {
    id("space.kscience.gradle.mpp")
    alias(spclibs.plugins.compose.compiler)
    alias(spclibs.plugins.compose.jb)
    `maven-publish`
}

kscience {
    jvm()
    wasmJs()

    useCoroutines()

    commonMain {
        api(projects.mapsKtChartsCore)
        api(compose.foundation)
        api(compose.ui)
    }
}

readme {
    description = "Interactive Compose Multiplatform chart renderer"
    maturity = space.kscience.gradle.Maturity.DEVELOPMENT
}

kotlin.sourceSets.named("jvmTest") {
    kotlin.srcDir(rootProject.file("benchmarks/src/jvmTest/kotlin"))
}
kotlin {
    sourceSets {
        val jvmTest by getting {
            dependencies { implementation(compose.desktop.currentOs) }
        }
    }
}
apply(from = rootProject.file("gradle/chart-benchmarks.gradle.kts"))
