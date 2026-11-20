package space.kscience.maps.charts

import androidx.compose.ui.geometry.Rect
import kotlin.math.sin
import kotlin.test.Test
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class CompositionRendererPipelinePerformanceTest {
    @Test
    fun workloads() {
        if (!ChartBenchmark.enabled) return
        for (window in listOf(600, 100_000)) for (sources in listOf(1, 2, 8)) for (views in listOf(1, 3)) {
            val stores = List(sources) { ChartDataStore() }
            val keys = stores.mapIndexed { index, store ->
                store.addXy("signal", xyData(List(window) { ChartPoint(it, index + sin(it / 12.0)) }))
            }
            val source = composeChartDataSources(stores)
            val spec = chart { keys.forEachIndexed { index, key -> line("line-$index", key) } }
            val controllers = List(views) { ChartController(spec, source) }
            val caches = List(views) { LineDecimationCache() }
            val payload = stores.first().snapshot.require(keys.first()).data
            val bounds = ChartBounds(ChartRange(0.0, window - 1.0), ChartRange(-1.0, sources + 1.0))
            val transform = ChartTransform(Rect(0f, 0f, 600f, 400f), bounds, ChartScale.Linear, ChartScale.Linear)
            ChartBenchmark.measure("composition.renderer.s$sources.w$window.v$views") {
                stores.first().replace(keys.first(), payload)
                controllers.forEachIndexed { index, controller ->
                    val chart = controller.resolve().requireResolved()
                    val drawing = ChartDrawing(PreparedChartGeometry(chart, transform), true, caches[index])
                    chart.spec.layers.forEach { layer ->
                        ChartBenchmark.consume(drawing.line(layer as LineChartLayer).getBounds())
                    }
                }
            }
        }
    }
}
