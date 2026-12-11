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

configure(listOf(project(":maps-kt-charts-core"), project(":maps-kt-charts-plotly"))) {
    tasks.withType<Zip>().matching { it.name.endsWith("ResourceArchive") }.configureEach {
        // Metadata advertises this artifact even with no resources. Keep the Zip task runnable
        // with a Gradle input that is not a copy source and cannot appear in the archive.
        inputs.file(project.buildFile).withPropertyName("resourcePublication")
            .withPathSensitivity(PathSensitivity.NONE).skipWhenEmpty()
    }
}

ksciencePublish {
    pom("https://github.com/lebmax/charts-kt") {
        useApache2Licence()
        useSPCTeam()
    }
}


