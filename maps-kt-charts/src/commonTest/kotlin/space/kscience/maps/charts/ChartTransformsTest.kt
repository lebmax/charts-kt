package space.kscience.maps.charts

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class ChartTransformsTest {
    @Test
    fun switchingToLogScaleResetsIncompatibleViewport() {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(1, 1), ChartPoint(2, 100))))
        val spec = chart { yAxis = ChartAxis(scale = ChartScale.Log()); line("signal", key) }
        val resolution = resolveChart(spec, data.snapshot)
        val chart = resolution.requireResolved()
        val state = ChartState(ChartBounds(ChartRange(0.0, 3.0), ChartRange(-10.0, 110.0)))
        assertTrue(!chart.containsViewport(state.viewport!!))
        state.update(resolution)
        assertEquals(null, state.viewport)
        assertTrue(!state.fittedInitially)
        assertTrue(chart.containsViewport(chart.effectiveBounds()))
    }

    @Test
    fun linearAndLogTransformsRoundTripAndZoomKeepsAnchor() {
        for (scale in listOf(ChartScale.Linear, ChartScale.Log())) {
            val bounds = ChartBounds(ChartRange(1.0, 100.0), ChartRange(1.0, 100.0))
            val plot = Rect(40f, 30f, 640f, 430f)
            val transform = ChartTransform(plot, bounds, scale, scale)
            val point = ChartPoint(10, 10)
            val screen = transform.toScreen(point)
            val restored = transform.toData(screen)
            assertEquals(point.x, restored.x, 0.0001)
            assertEquals(point.y, restored.y, 0.0001)
            val zoomed = ChartTransform(plot, transform.zoom(2.0, screen), scale, scale)
            assertEquals(screen.x, zoomed.toScreen(point).x, 0.001f)
            assertEquals(screen.y, zoomed.toScreen(point).y, 0.001f)
            val panned = transform.pan(Offset(20f, 10f))
            assertTrue(panned.x.min < bounds.x.min)
            assertTrue(panned.y.min > bounds.y.min)
        }
    }

    @Test
    fun guttersKeepPlotInsideSmallCanvasAndArgbIsUnpacked() {
        val plot = boundedPlotRect(Size(200f, 100f), 180f, 90f, 180f, 90f)
        assertTrue(plot.left >= 0 && plot.right <= 200f && plot.width > 0)
        assertTrue(plot.top >= 0 && plot.bottom <= 100f && plot.height > 0)
        assertEquals(0xFF636EFA.toInt(), ChartTheme.PLOTLY_BLUE.composeColor().toArgb())
    }

    @Test
    fun groupedBarsSeparateAndStackedBarsShareBoundaries() {
        val data = ChartDataStore()
        val a = data.addXy("a", xyData(listOf(ChartPoint(1, 2))))
        val b = data.addXy("b", xyData(listOf(ChartPoint(1, 3))))
        val transform = ChartTransform(Rect(0f, 0f, 400f, 400f), ChartBounds(ChartRange(0.0, 2.0), ChartRange(0.0, 6.0)), ChartScale.Linear, ChartScale.Linear)
        val spec = chart { bar("a", a); bar("b", b) }
        val grouped = computeBarGeometry(resolveChart(spec, data.snapshot).requireResolved(), transform)
        assertTrue(grouped[0].rect.right <= grouped[1].rect.left)
        val stacked = computeBarGeometry(resolveChart(spec.copy(barMode = BarMode.Stack), data.snapshot).requireResolved(), transform)
        assertEquals(0.0, stacked[0].baseline)
        assertEquals(2.0, stacked[1].baseline)
        assertEquals(stacked[0].rect.top, stacked[1].rect.bottom, 0.001f)
    }

    @Test
    fun viewStateIsIndependentAndReplaceClearsOldHits() {
        val data = ChartDataStore()
        val key = data.addXy("signal", xyData(listOf(ChartPoint(0, 2))))
        val layer = LineChartLayer("signal", key)
        val chart = resolveChart(ChartSpec(listOf(layer)), data.snapshot).requireResolved()
        val hit = ChartHit.Point(layer.id, key, chart.xySnapshot(layer).generation, chart.xy(layer).sampleIdAt(0))
        val first = ChartState(null)
        val second = ChartState(null)
        first.selection = setOf(hit)
        second.selection = setOf(hit)
        first.clearSelection()
        assertEquals(setOf(hit), second.selection)
        data.replace(key, xyData(listOf(ChartPoint(0, 2))))
        val replaced = resolveChart(ChartSpec(listOf(layer)), data.snapshot)
        second.update(replaced)
        assertTrue(second.selection.isEmpty())
        val invalid = ChartResolution.Invalid(chart.spec, data.snapshot.revision, listOf(ChartDiagnostic(layer.id, "Invalid test snapshot")))
        second.update(invalid)
        assertEquals(invalid.errors, second.validationErrors)
        second.update(replaced)
        assertTrue(second.validationErrors.isEmpty())
    }

    @Test
    fun tooltipUsesCurrentCoordinatesAndTimeFormatting() {
        val data = ChartDataStore()
        val instant = Instant.parse("2026-11-20T12:00:00Z")
        val key = data.addXy("time", xyData(listOf(chartPoint(instant, 2))))
        val layer = LineChartLayer("time", key)
        val chart = resolveChart(ChartSpec(listOf(layer), xAxis = ChartAxis(scale = ChartScale.Time())), data.snapshot).requireResolved()
        val hit = ChartHit.Point("time", key, chart.xySnapshot(layer).generation, chart.xy(layer).sampleIdAt(0))
        val text = defaultChartTooltip(chart, chart.effectiveBounds(), hit)
        assertTrue(text.contains("12:00"))
        assertTrue(text.contains("2"))
    }
}
