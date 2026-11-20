package space.kscience.maps.charts.plotly

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import space.kscience.maps.charts.ChartController
import space.kscience.maps.charts.ChartDataStore
import space.kscience.maps.charts.ChartPoint
import space.kscience.maps.charts.ChartSpec
import space.kscience.maps.charts.LineChartLayer
import space.kscience.maps.charts.composeChartDataSources
import space.kscience.maps.charts.xyData
import space.kscience.maps.charts.BarMode
import space.kscience.maps.charts.ChartAxis
import space.kscience.maps.charts.ChartPart
import space.kscience.maps.charts.chart
import space.kscience.maps.charts.composeCharts
import space.kscience.plotly.models.Visible

@OptIn(ExperimentalCoroutinesApi::class)
class ChartControllerIntegrationTest {
    @Test
    fun reorderingScopedPartsKeepsTraceIdentityAndOriginalBindings() = runTest {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("signal", xyData(listOf(ChartPoint(0, 1))))
        val kb = b.addXy("signal", xyData(listOf(ChartPoint(0, 2))))
        val left = ChartPart("left", chart { line("line", ka) }, a)
        val right = ChartPart("right", chart { line("line", kb) }, b)
        val original = composeCharts(listOf(left, right), ChartAxis(), ChartAxis(), BarMode.Overlay)
        val controller = original.createController()
        val binding = controller.bindPlotly(this)
        try {
            runCurrent()
            val traceA = binding.plot.data[0]
            val traceB = binding.plot.data[1]
            traceB.x.doubles = doubleArrayOf(77.0)
            val reordered = composeCharts(listOf(right, left), ChartAxis(), ChartAxis(), BarMode.Overlay)
            controller.replaceSpec(reordered.spec)
            runCurrent()
            assertSame(traceB, binding.plot.data[0])
            assertSame(traceA, binding.plot.data[1])
            assertEquals(listOf(77.0), traceB.x.doubles.toList())
            val reorderedLeft = controller.spec.value.layers.first { it.id == original.layerId("left", "line") }
            assertSame(ka, (reorderedLeft as LineChartLayer).data)
            a.append(ka, listOf(ChartPoint(1, 3)))
            runCurrent()
            assertEquals(listOf(0.0, 1.0), traceA.x.doubles.toList())
            assertEquals(listOf(77.0), traceB.x.doubles.toList())
        } finally {
            binding.close()
        }
    }

    @Test
    fun bindingsPreserveSourceCoordinatesAndHaveIndependentLifetimes() = runTest {
        val storeA = ChartDataStore()
        val storeB = ChartDataStore()
        val keyA = storeA.addXy("signal", xyData(listOf(ChartPoint(0, 1))))
        val keyB = storeB.addXy("signal", xyData(listOf(ChartPoint(0, 2))))
        val spec = ChartSpec(listOf(LineChartLayer("a", keyA), LineChartLayer("b", keyB)))
        val source = composeChartDataSources(storeA, storeB)
        val controllerA = ChartController(spec, source)
        val controllerB = ChartController(spec, source)
        val bindingA = controllerA.bindPlotly(this)
        val bindingB = controllerB.bindPlotly(this)
        runCurrent()

        val plotA = bindingA.plot
        val traceA = plotA.data[0]
        val traceB = plotA.data[1]
        val otherTraceA = bindingB.plot.data[0]
        assertEquals(listOf(0.0), traceA.x.doubles.toList())
        assertEquals(listOf(0.0), traceB.x.doubles.toList())

        traceB.x.doubles = doubleArrayOf(20.0)
        traceB.y.doubles = doubleArrayOf(30.0)
        storeA.append(keyA, listOf(ChartPoint(1, 3)))
        runCurrent()

        assertSame(plotA, bindingA.plot)
        assertSame(traceA, bindingA.plot.data[0])
        assertSame(traceB, bindingA.plot.data[1])
        assertEquals(listOf(0.0, 1.0), traceA.x.doubles.toList())
        assertEquals(listOf(20.0), traceB.x.doubles.toList())
        assertEquals(listOf(30.0), traceB.y.doubles.toList())

        controllerA.setLayerVisible("a", false)
        runCurrent()
        assertEquals(Visible.`false`, bindingA.plot.data[0].visible)
        assertEquals(Visible.`true`, bindingB.plot.data[0].visible)
        assertSame(otherTraceA, bindingB.plot.data[0])

        bindingA.close()
        assertFalse(bindingA.job.isActive)
        val appliedRevisionAfterClose = bindingA.appliedDataRevision.value
        storeB.append(keyB, listOf(ChartPoint(1, 4)))
        runCurrent()

        assertEquals(appliedRevisionAfterClose, bindingA.appliedDataRevision.value)
        assertEquals(listOf(0.0, 1.0), bindingB.plot.data[1].x.doubles.toList())
        bindingB.close()
    }
}
