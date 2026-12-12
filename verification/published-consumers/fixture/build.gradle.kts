plugins {
    kotlin("multiplatform") apply false
    id("org.jetbrains.kotlin.plugin.compose") apply false
    id("org.jetbrains.compose") apply false
}

apply(from = "graphs.gradle.kts")

tasks.register("qualifyConsumers") {
    dependsOn(":facade:jvmTest", ":facade:wasmJsBrowserTest")
    for (module in listOf("core", "renderer", "facade", "plotly")) {
        dependsOn(":${module}:verifyGraph")
        dependsOn(":${module}:compileKotlinJvm")
        if (module != "plotly") dependsOn(":${module}:compileKotlinWasmJs")
        if (module == "core" || module == "plotly") dependsOn(":${module}:compileKotlinJs")
    }
}
