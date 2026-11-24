package space.kscience.maps.charts

import space.kscience.maps.charts.benchmarks.ChartBenchmark
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class RegressionControlsPipelinePerformanceTest {
    @Test
    fun cached600LongerBatch() = measure(600, "sorted", reused = true, batch = 8192)

    @Test
    fun unsorted100kLongerBatch() = measure(100_000, "inversion", reused = false, batch = 8192)

    @Test
    fun matchedCacheLifecycle() {
        for (shape in listOf("sorted", "inversion", "shuffled")) {
            for (reused in listOf(false, true)) measure(600, shape, reused, batch = 1024)
        }
    }

    private fun measure(size: Int, shape: String, reused: Boolean, batch: Int) {
        if (!ChartBenchmark.enabled) return
        val points = List(size) { ChartPoint(it.toDouble(), sin(it / 12.0)) }.toMutableList()
        when (shape) {
            "inversion" -> {
                val middle = size / 2
                val point = points[middle]
                points[middle] = points[middle + 1]
                points[middle + 1] = point
            }
            "shuffled" -> points.shuffle(Random(1729))
        }
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(points))
        val layer = LineChartLayer("signal", key)
        val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        val viewport = ChartRange(0.0, (size - 1).toDouble())
        val cache = LineDecimationCache()
        val expected = decimateLineIndices(chart.xy(layer), LineDecimationRequest(viewport, 390))
        assertEquals(expected, cache.get(chart, layer, viewport, ChartScale.Linear, 390))
        val lifecycle = if (reused) "reuse" else "fresh"
        ChartBenchmark.measure("regression.cache.$shape.n$size.$lifecycle.batch$batch.p95_batch") {
            repeat(batch) {
                val target = if (reused) cache else LineDecimationCache()
                ChartBenchmark.consume(target.get(chart, layer, viewport, ChartScale.Linear, 390))
            }
        }
        assertEquals(points, chart.xy(layer).points)
    }
}
