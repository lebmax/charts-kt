apply(from = "graphs.gradle.kts")

tasks.register("qualifyCore") {
    dependsOn(":core:verifyGraph", ":core:compileKotlinJvm", ":core:compileKotlinJs", ":core:compileKotlinWasmJs")
}
