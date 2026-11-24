package space.kscience.maps.charts

import androidx.compose.ui.geometry.Rect
import space.kscience.maps.charts.benchmarks.ChartBenchmark
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StackedRendererPipelinePerformanceTest {
    @Test
    fun appendResolveAndPrepareIndependentSources() {
        if (!ChartBenchmark.enabled) return
        for (size in listOf(600, 100_000)) for (views in listOf(1, 3)) {
            for (mode in listOf(BarMode.Stack, BarMode.Overlay)) measure(size, views, mode)
        }
    }

    private fun measure(size: Int, views: Int, mode: BarMode) {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val keyA = a.addXy("a", xyData(List(size) { ChartPoint(it, sin(it / 12.0)) }))
        val keyB = b.addXy("b", xyData(List(size) { ChartPoint(1_000_000_000.0 + it, 0.5) }))
        val oldA = a.snapshot.require(keyA).data
        val oldB = b.snapshot
        val source = composeChartDataSources(a, b)
        val lineA = LineChartLayer("line-a", keyA)
        val lineB = LineChartLayer("line-b", keyB)
        val areaA = AreaChartLayer("area-a", keyA)
        val firstBar = BarChartLayer("bar-first", keyA, width = 0.8)
        val secondBar = BarChartLayer("bar-second", keyA, width = 0.8)
        val spec = ChartSpec(
            listOf(lineA, lineB, areaA, firstBar, secondBar),
            xAxis = ChartAxis(range = ChartRange(0.0, size.toDouble())),
            yAxis = ChartAxis(range = ChartRange(-3.0, 3.0)),
            barMode = mode,
        )
        val caches = List(views) { LineDecimationCache() }
        var next = size
        val action = {
            val x = next++
            a.append(keyA, listOf(ChartPoint(x, sin(x / 12.0))), maxPoints = size)
            val snapshot = source.snapshot
            val transform = ChartTransform(
                Rect(0f, 0f, 600f, 400f),
                ChartBounds(ChartRange(x - size * 0.55, x - size * 0.45), ChartRange(-3.0, 3.0)),
                ChartScale.Linear,
                ChartScale.Linear,
            )
            repeat(views) { index ->
                val chart = resolveChart(spec, snapshot).requireResolved()
                val geometry = PreparedChartGeometry(chart, transform)
                val drawing = ChartDrawing(geometry, true, caches[index])
                var checksum = drawing.line(lineA).getBounds().left.toDouble() +
                    drawing.line(lineB).getBounds().right + drawing.area(areaA).getBounds().bottom
                for (layer in listOf(firstBar, secondBar)) {
                    val bars = geometry.bars(layer.id)
                    checksum += bars.size
                    for (bar in bars) checksum += bar.rect.left + bar.rect.top + bar.rect.right + bar.rect.bottom
                }
                ChartBenchmark.consume(checksum)
            }
        }
        action()
        assertEquals(size, a.snapshot.require(keyA).data.size)
        assertSame(oldB, b.snapshot)
        assertSame(oldB.require(keyB).data, source.snapshot.require(keyB).data)
        ChartBenchmark.measure("pipeline.stacked.append.resolve.prepare.n$size.v$views.${mode.name.lowercase()}") { action() }
        val latest = a.snapshot.require(keyA).data
        assertEquals(size, latest.size)
        assertEquals((next - size).toLong(), latest.sampleIdAt(0))
        assertEquals((next - 1).toLong(), latest.sampleIdAt(size - 1))
        assertEquals(0.0, oldA.xAt(0))
        assertEquals((size - 1).toDouble(), oldA.xAt(size - 1))
        assertSame(oldB, b.snapshot)
        assertTrue(next > size)
    }
}
