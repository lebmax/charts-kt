package space.kscience.maps.charts.plotly

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import space.kscience.maps.charts.*
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class PlotlyPipelinePerformanceTest {
    @Test
    fun workloads() = runBlocking {
        if (!ChartBenchmark.enabled) return@runBlocking
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(10_000) { ChartPoint(it + 1, it % 7 + 1) }))
        for (kind in listOf("line", "area", "bar")) {
            val store = ChartStore(chart {
                when (kind) {
                    "line" -> line("signal", key)
                    "area" -> area("signal", key, baseline = 1.0)
                    else -> bar("signal", key)
                }
            }, data)
            val binding = store.bindPlotly(this)
            var flip = false
            ChartBenchmark.measure("plotly.style.$kind.10000") {
                flip = !flip
                val spec = store.spec.value.copy(layers = store.spec.value.layers.map {
                    when (it) {
                        is LineChartLayer -> it.copy(name = if (flip) "A" else "B")
                        is AreaChartLayer -> it.copy(name = if (flip) "A" else "B")
                        is BarChartLayer -> it.copy(name = if (flip) "A" else "B")
                        else -> it
                    }
                })
                store.replaceSpec(spec)
                runBlocking { while (binding.status.value.spec !== spec) yield() }
                ChartBenchmark.consume(binding.plot)
            }
            binding.close()
        }
    }
}
