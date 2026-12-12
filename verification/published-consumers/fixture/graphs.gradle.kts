import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentSelector
import org.gradle.api.artifacts.result.ResolvedDependencyResult

subprojects {
    val consumer = project.name
    val module = when (consumer) {
        "renderer" -> "maps-kt-charts"
        "facade" -> "maps-kt-charts-compose-facade"
        "core", "plotly" -> "maps-kt-charts-$consumer"
        else -> error("Unknown consumer: $consumer")
    }
    val version = providers.gradleProperty("chartVersion").get()
    val targets = when (consumer) {
        "core" -> listOf("jvm", "js", "wasmJs")
        "plotly" -> listOf("jvm", "js")
        else -> listOf("jvm", "wasmJs")
    }

    tasks.register("verifyGraph") {
        doLast {
            if (consumer == "core") {
                check(!plugins.hasPlugin("org.jetbrains.compose") && !plugins.hasPlugin("org.jetbrains.kotlin.plugin.compose"))
            }
            for (target in targets) for (usage in listOf("CompileClasspath", "RuntimeClasspath")) {
                val config = configurations.getByName(target + usage)
                val graph = config.incoming.resolutionResult
                val root = graph.rootComponent.get().id
                var foundDirectModule = false
                for (edge in graph.allDependencies) {
                    check(edge is ResolvedDependencyResult) { "Unresolved dependency in ${config.name}: ${edge.requested}" }
                    val request = edge.requested as? ModuleComponentSelector ?: continue
                    if (request.group != "space.kscience" || !request.module.startsWith("maps-kt-charts")) continue
                    val actual = edge.selected.id
                    check(actual is ModuleComponentIdentifier && actual.group == request.group &&
                        actual.module == request.module && actual.version == request.version) {
                        "Expected Maven module ${request.displayName}, selected ${actual.displayName} in $consumer:${config.name}"
                    }
                    if (edge.from.id == root && !edge.isConstraint && request.module == module && request.version == version) {
                        foundDirectModule = true
                    }
                }
                check(foundDirectModule) { "Missing direct dependency space.kscience:$module:$version in ${config.name}" }
                if (consumer == "core") {
                    for (component in graph.allComponents) {
                        if (component.id == root) continue
                        val id = component.id as? ModuleComponentIdentifier
                            ?: error("Unexpected non-Maven dependency: ${component.id}")
                        val name = "${id.group}:${id.module}".lowercase()
                        check(listOf("compose", "androidx.", "com.android", "dataframe", "plotly", "skiko").none { it in name } &&
                            !(id.group == "space.kscience" && id.module.startsWith("maps-kt-charts") && !id.module.startsWith(module))) {
                            "Unexpected core dependency in ${config.name}: $id"
                        }
                    }
                }
                println("Verified $consumer:${config.name} -> space.kscience:$module:$version")
            }
        }
    }
}
