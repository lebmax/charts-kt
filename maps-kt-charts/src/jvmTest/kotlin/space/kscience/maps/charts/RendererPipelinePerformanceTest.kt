package space.kscience.maps.charts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class RendererPipelinePerformanceTest {
    @Test
    fun workloads() {
        if (!ChartBenchmark.enabled) return
        for (size in listOf(256, 1024)) {
            val data = ChartDataStore()
            val coordinates = List(size) { it.toDouble() }
            val key = data.addGrid("grid", gridData(coordinates, coordinates, List(size) { List(size) { 1.0 } }))
            val chart = resolveChart(chart { heatmap("grid", key) }, data.snapshot).requireResolved()
            val transform = ChartTransform(Rect(0f, 0f, 1000f, 700f), chart.effectiveBounds(), ChartScale.Linear, ChartScale.Linear)
            val geometry = PreparedChartGeometry(chart, transform)
            ChartBenchmark.measure("renderer.heatmapHit.$size") {
                ChartBenchmark.consume(hitTest(geometry, Offset(900f, 600f), 12f))
            }
            ChartBenchmark.measure("renderer.coldHeatmapHit.$size") {
                ChartBenchmark.consume(hitTest(chart, transform, Offset(900f, 600f), 12f))
            }
        }
        val data = ChartDataStore()
        val key = data.addXy("bars", xyData(List(10_000) { ChartPoint(it, it % 7 + 1) }))
        val chart = resolveChart(chart { bar("bars", key) }, data.snapshot).requireResolved()
        val transform = ChartTransform(Rect(0f, 0f, 1000f, 700f), chart.effectiveBounds(), ChartScale.Linear, ChartScale.Linear)
        ChartBenchmark.measure("renderer.barGeometry.10000") { ChartBenchmark.consume(computeBarGeometry(chart, transform)) }
        val geometry = PreparedChartGeometry(chart, transform)
        ChartBenchmark.measure("renderer.barHit.10000") { ChartBenchmark.consume(hitTest(geometry, Offset(900f, 600f), 12f)) }
        val line = LineChartLayer("line", key)
        val lineChart = resolveChart(ChartSpec(listOf(line)), data.snapshot).requireResolved()
        val cache = LineDecimationCache()
        ChartBenchmark.measure("renderer.decimation.cached") { ChartBenchmark.consume(cache.get(lineChart, line, transform.viewport.x, ChartScale.Linear, 1000)) }
    }
}
