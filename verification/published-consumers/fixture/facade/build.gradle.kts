import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}
val chartVersion: String by project

kotlin {
    jvmToolchain(17)
    jvm()
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { browser({ testTask { useKarma { useChromeHeadless() } } }) }
    sourceSets.commonMain.dependencies { implementation("space.kscience:maps-kt-charts-compose-facade:$chartVersion") }
    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
        @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
        implementation(compose.uiTest)
    }
    sourceSets.jvmTest.dependencies { implementation(compose.desktop.currentOs) }
}
