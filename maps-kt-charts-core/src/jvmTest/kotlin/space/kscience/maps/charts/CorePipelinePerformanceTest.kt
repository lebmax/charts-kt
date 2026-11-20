package space.kscience.maps.charts

import kotlin.math.sin
import kotlin.test.Test
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class CorePipelinePerformanceTest {
    @Test
    fun workloads() {
        if (!ChartBenchmark.enabled) return
        println("CHART_ENV ${System.getProperty("java.vm.name")} ${System.getProperty("java.version")} ${System.getProperty("os.name")} ${System.getProperty("os.arch")}")
        for (window in listOf(600, 100_000)) for (batchSize in listOf(1, 100)) for (views in listOf(1, 3)) {
            val data = ChartDataStore()
            val key = data.addXy("signal", xyData(List(window) { ChartPoint(it, sin(it / 12.0)) }))
            val stores = List(views) { ChartStore(chart { line("signal", key) }, data) }
            var next = window.toDouble()
            ChartBenchmark.measure("core.update.w$window.b$batchSize.v$views") {
                val batch = List(batchSize) { ChartPoint(next++, sin(next / 12.0)) }
                data.append(key, batch, window)
                for (store in stores) ChartBenchmark.consume(store.resolve().requireResolved().effectiveBounds())
            }
        }
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(600) { ChartPoint(it, it) }))
        var next = 600
        ChartBenchmark.measure("core.transaction.multiAppend") {
            data.update {
                repeat(4) { append(key, List(25) { ChartPoint(next, next++) }, 600) }
            }
            ChartBenchmark.consume(data.snapshot)
        }
        val grid = data.addGrid("grid", gridData((0..1024).map(Int::toDouble), listOf(0.0), listOf(List(1025) { 1.0 })))
        val spec = chart { heatmap("grid", grid) }
        ChartBenchmark.measure("core.resolve.grid") { ChartBenchmark.consume(resolveChart(spec, data.snapshot)) }
    }
}
