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
