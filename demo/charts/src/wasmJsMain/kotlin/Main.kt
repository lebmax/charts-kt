@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.CanvasBasedWindow

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    CanvasBasedWindow("Charts demo", canvasElementId = "ComposeTarget") {
        if (query("benchmark") == "pipeline") {
            val size = when (query("size")) {
                "100000" -> 100_000
                else -> 600
            }
            val batch = if (query("batch") == "100") 100 else 1
            val views = if (query("views") == "3") 3 else 1
            val scale = if (query("scale") == "time") "time" else "numeric"
            PipelineDiagnostic(size, batch, views, scale, ::emit)
        } else {
            ChartsDemoApp()
        }
    }
}

private fun query(name: String): String = js("new URLSearchParams(window.location.search).get(name) || ''")

private fun emit(value: String): Unit = js("{ (window.__chartDiagnostics ||= []).push(JSON.parse(value)); }")
