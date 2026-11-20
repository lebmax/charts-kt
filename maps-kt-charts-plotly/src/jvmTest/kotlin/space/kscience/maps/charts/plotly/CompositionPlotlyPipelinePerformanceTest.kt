package space.kscience.maps.charts.plotly

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.lang.ref.Reference
import java.lang.ref.WeakReference
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import space.kscience.maps.charts.*
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class CompositionPlotlyPipelinePerformanceTest {
    @Test
    fun closedBindingsAndControllersAreReleased() = runBlocking {
        if (!ChartBenchmark.enabled) return@runBlocking
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("signal", xyData(listOf(ChartPoint(0, 1))))
        val kb = b.addXy("signal", xyData(listOf(ChartPoint(0, 2))))
        val source = composeChartDataSources(a, b)
        val spec = chart { line("a", ka); line("b", kb) }
        val released = closeBindingFixture(source, spec)
        repeat(20) {
            if (released.any { it.get() != null }) {
                System.gc()
                Thread.sleep(20)
            }
        }
        Reference.reachabilityFence(source)
        assertEquals(0, released.count { it.get() != null }, "Closed views must not be retained by the live source")
        println("CHART_RETENTION,closed-controllers-bindings-plots-collected,true")
    }

    private suspend fun closeBindingFixture(source: ChartDataSource, spec: ChartSpec): List<WeakReference<Any>> =
        coroutineScope {
            buildList {
                repeat(100) {
                    val controller = ChartController(spec, source)
                    val binding = controller.bindPlotly(this@coroutineScope)
                    yield()
                    add(WeakReference(controller))
                    add(WeakReference(binding))
                    add(WeakReference(binding.plot))
                    binding.close()
                    binding.job.join()
                }
            }
        }

    @Test
    fun workloads() = runBlocking {
        if (!ChartBenchmark.enabled) return@runBlocking
        for (window in listOf(600, 100_000)) for (sources in listOf(1, 2, 8)) for (views in listOf(1, 3)) {
            val stores = List(sources) { ChartDataStore() }
            val keys = stores.mapIndexed { index, store ->
                store.addXy("signal", xyData(List(window) { ChartPoint(it, index + sin(it / 12.0)) }))
            }
            val source = composeChartDataSources(stores)
            val spec = chart { keys.forEachIndexed { index, key -> line("line-$index", key) } }
            val bindings = List(views) { ChartController(spec, source).bindPlotly(this) }
            val payload = stores.first().snapshot.require(keys.first()).data
            try {
                ChartBenchmark.measure("composition.plotly.live.s$sources.w$window.v$views") {
                    stores.first().replace(keys.first(), payload)
                    val target = source.snapshot.revision
                    runBlocking {
                        withTimeout(5_000L) {
                            while (bindings.any { it.appliedDataRevision.value != target }) yield()
                        }
                    }
                    bindings.forEach { ChartBenchmark.consume(it.plot) }
                }
                ChartBenchmark.measure("composition.plotly.export.s$sources.w$window.v$views") {
                    val snapshot = source.snapshot
                    repeat(views) { ChartBenchmark.consume(spec.toPlotly(snapshot)) }
                }
            } finally {
                bindings.forEach(PlotlyBinding::close)
            }
        }
    }
}
