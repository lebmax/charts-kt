pluginManagement {
    repositories { gradlePluginPortal(); mavenCentral(); google() }
    plugins {
        kotlin("multiplatform") version "2.2.20"
        id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
        id("org.jetbrains.compose") version "1.8.2"
    }
}

dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { maven(file(providers.gradleProperty("chartRepo").get())) }
            filter { includeModuleByRegex("space\\.kscience", "maps-kt-charts.*") }
        }
        mavenCentral()
        google()
        maven("https://repo.kotlin.link")
    }
}
if (providers.gradleProperty("coreOnly").isPresent) {
    rootProject.name = "headless-chart-consumer"
    rootProject.buildFileName = "headless.gradle.kts"
    include(":core")
} else {
    rootProject.name = "published-chart-consumers"
    include(":core", ":renderer", ":facade", ":plotly")
}
