package space.kscience.maps.charts.plotly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import space.kscience.maps.charts.*
import space.kscience.maps.charts.benchmarks.ChartBenchmark
import space.kscience.plotly.models.Scatter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class PlotlyRegressionPipelinePerformanceTest {
    @Test
    fun styleSpecConstruction() {
        if (!ChartBenchmark.enabled) return
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(100_000) { ChartPoint(it, it + 1) }))
        var red = false
        ChartBenchmark.measure("diagnostic.plotly.style.spec-construction") {
            red = !red
            ChartBenchmark.consume(chart {
                line("signal", key, style = ChartLineStyle(color = color(red)))
            })
        }
    }

    @Test
    fun styleSynchronousValidation() {
        if (!ChartBenchmark.enabled) return
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(100_000) { ChartPoint(it, it + 1) }))
        val specs = listOf(false, true).map { red -> chart {
            line("signal", key, style = ChartLineStyle(color = color(red)))
        } }
        val controller = ChartController(specs[0], data)
        val original = data.snapshot
        var index = 0
        ChartBenchmark.measure("diagnostic.plotly.style.sync-validate-publish.prebuilt") {
            index = 1 - index
            controller.replaceSpec(specs[index])
            ChartBenchmark.consume(controller.spec.value)
        }
        assertSame(original, data.snapshot)
    }

    @Test
    fun presentationReconcileWithoutFlow() {
        if (!ChartBenchmark.enabled) return
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(List(100_000) { ChartPoint(it, it + 1) }))
        val specs = listOf(false, true).map { red -> chart {
            line("signal", key, style = ChartLineStyle(color = color(red)))
        } }
        val resolutions = specs.map { resolveChart(it, data.snapshot) }
        withPausedBinding(ChartController(specs[0], data)) { binding ->
            val trace = assertIs<Scatter>(binding.plot.data.single())
            trace.x.doubles = doubleArrayOf(-1.0)
            trace.y.doubles = doubleArrayOf(-2.0)
            var index = 0
            val reconcile = PlotlyBinding::class.java.getDeclaredMethod("reconcile", ChartResolution::class.java).apply {
                isAccessible = true
            }
            ChartBenchmark.measure("diagnostic.plotly.style.reconcile.pre-resolved.reflective") {
                index = 1 - index
                reconcile.invoke(binding, resolutions[index])
                ChartBenchmark.consume(binding.plot)
            }
            assertSame(trace, binding.plot.data.single())
            assertContentEquals(doubleArrayOf(-1.0), trace.x.doubles)
            assertContentEquals(doubleArrayOf(-2.0), trace.y.doubles)
        }
    }

    @Test
    fun numericReconcileWithoutFlow() {
        if (!ChartBenchmark.enabled) return
        val a = ChartDataStore()
        val b = ChartDataStore()
        val keyA = a.addXy("a", xyData(List(600) { ChartPoint(it, it + 1) }))
        val keyB = b.addXy("b", xyData(List(600) { ChartPoint(it, it + 2) }))
        val source = composeChartDataSources(a, b)
        val spec = chart {
            line("a", keyA)
            area("area", keyA, baseline = 1.0)
            line("b", keyB)
        }
        val first = resolveChart(spec, source.snapshot)
        a.append(keyA, listOf(ChartPoint(600, 601)), maxPoints = 600)
        val second = resolveChart(spec, source.snapshot)
        val originalB = b.snapshot
        withPausedBinding(ChartController(spec, source)) { binding ->
            val traceB = binding.plot.data[2]
            traceB.y.doubles = doubleArrayOf(-3.0)
            val reconcile = PlotlyBinding::class.java.getDeclaredMethod("reconcile", ChartResolution::class.java).apply {
                isAccessible = true
            }
            var alternate = false
            ChartBenchmark.measure("diagnostic.plotly.numeric600.reconcile.pre-resolved.reflective") {
                alternate = !alternate
                reconcile.invoke(binding, if (alternate) first else second)
                ChartBenchmark.consume(binding.plot)
            }
            assertEquals(600, binding.plot.data[0].x.doubles.size)
            assertSame(originalB, b.snapshot)
            assertSame(traceB, binding.plot.data[2])
            assertContentEquals(doubleArrayOf(-3.0), traceB.y.doubles)
        }
    }

    private fun withPausedBinding(controller: ChartController, action: (PlotlyBinding) -> Unit) {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val binding = controller.bindPlotly(scope)
        try {
            action(binding)
        } finally {
            binding.close()
            scope.cancel()
            dispatcher.scheduler.runCurrent()
        }
    }

    private fun color(red: Boolean): ChartColor = if (red) ChartColor(0xFFFF0000u) else ChartColor(0xFF0000FFu)
}
