package space.kscience.maps.charts

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ChartDrawingTest {
    @Test
    fun repeatedOverlayFramesReusePreparedPathsAndLeaveOlderFramesUnchanged() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(List(30) { ChartPoint(it, it % 7 + 1) }))
        val line = LineChartLayer("line", key)
        val area = AreaChartLayer("area", key, baseline = 1.0)
        val spec = ChartSpec(listOf(line, area))
        val chart = resolveChart(spec, store.snapshot).requireResolved()
        val transform = ChartTransform(Rect(0f, 0f, 600f, 400f), chart.effectiveBounds(), ChartScale.Linear, ChartScale.Linear)
        val drawing = ChartDrawing(PreparedChartGeometry(chart, transform), true, LineDecimationCache())
        val path = drawing.line(line)
        val fill = drawing.area(area)
        val bounds = path.getBounds()
        repeat(120) {
            assertSame(path, drawing.line(line))
            assertSame(path, drawing.line(area))
            assertSame(fill, drawing.area(area))
        }
        store.append(key, listOf(ChartPoint(40, 10)))
        val next = resolveChart(spec, store.snapshot).requireResolved()
        val nextDrawing = ChartDrawing(PreparedChartGeometry(next, transform), true, LineDecimationCache())
        nextDrawing.line(line)
        assertEquals(bounds, path.getBounds())
        assertSame(path, drawing.line(line))
    }
}
