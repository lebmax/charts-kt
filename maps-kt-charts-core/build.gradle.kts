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
