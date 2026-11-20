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
