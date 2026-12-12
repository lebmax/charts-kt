import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins { kotlin("multiplatform") }
val chartVersion: String by project

kotlin {
    jvmToolchain(17)
    jvm()
    js { browser() }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { browser() }
    sourceSets.commonMain.dependencies { implementation("space.kscience:maps-kt-charts-core:$chartVersion") }
}
