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
