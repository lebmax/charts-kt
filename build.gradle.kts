import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinJsTargetDsl
import space.kscience.gradle.useApache2Licence
import space.kscience.gradle.useSPCTeam

plugins {
    id("space.kscience.gradle.project")
}

allprojects {
    group = "space.kscience"
    version = "0.4.0-dev-8-standalone"

    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        val moduleName = "maps-kt${project.path.replace(':', '-')}"
        extensions.configure<KotlinMultiplatformExtension> {
            targets.withType<KotlinJsTargetDsl>().configureEach {
                // Keep JS/Wasm entry point names stable after changing the root project name.
                outputModuleName.set(moduleName)
            }
        }
    }
}

ksciencePublish {
    // Preserve source provenance until a standalone remote is configured.
    pom("https://github.com/SciProgCentre/maps-kt") {
        useApache2Licence()
        useSPCTeam()
    }
}


