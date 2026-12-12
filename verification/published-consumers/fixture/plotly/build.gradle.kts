plugins { kotlin("multiplatform") }
val chartVersion: String by project

kotlin {
    jvmToolchain(17)
    jvm()
    js { browser() }
    sourceSets.commonMain.dependencies { implementation("space.kscience:maps-kt-charts-plotly:$chartVersion") }
}
