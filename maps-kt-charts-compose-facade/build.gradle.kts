plugins {
    id("space.kscience.gradle.mpp")
    alias(spclibs.plugins.compose.compiler)
    alias(spclibs.plugins.compose.jb)
    `maven-publish`
}

kscience {
    jvm()
    wasmJs()

    commonMain {
        api(projects.mapsKtCharts)
    }

    commonTest {
        @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
        implementation(compose.uiTest)
    }
}

kotlin {
    sourceSets {
        val jvmTest by getting {
            dependencies { implementation(compose.desktop.currentOs) }
        }
    }
}

readme {
    description = "Compose chart view over an application-owned live data source"
    maturity = space.kscience.gradle.Maturity.DEVELOPMENT
}
