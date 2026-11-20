package space.kscience.maps.charts

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartGeometryTest {
    @Test
    fun hitTestFindsPointBarAndHeatmapCell() {
        val store = ChartDataStore()
        val points = store.addXy("points", xyData(listOf(ChartPoint(1, 2))))
        val bars = store.addXy("bars", xyData(listOf(ChartPoint(3, 4))))
        val matrix = store.addGrid("matrix", gridData(listOf(5.0), listOf(6.0), listOf(listOf(7.0))))
        val chart = resolveChart(chart { scatter("points", points); bar("bars", bars); heatmap("matrix", matrix) }, store.snapshot).requireResolved()
        val transform = ChartTransform(Rect(0f, 0f, 600f, 600f), ChartBounds(ChartRange(0.0, 6.0), ChartRange(0.0, 7.0)), ChartScale.Linear, ChartScale.Linear)

        assertIs<ChartHit.Point>(hitTest(chart, transform, transform.toScreen(ChartPoint(1, 2)), 8f))
        assertIs<ChartHit.Bar>(hitTest(chart, transform, transform.toScreen(ChartPoint(3, 2)), 8f))
        assertIs<ChartHit.Cell>(hitTest(chart, transform, transform.toScreen(ChartPoint(5, 6)), 8f))
    }

    @Test
    fun cacheUsesDatasetIdentityAndRevision() {
        val firstStore = ChartDataStore()
        val secondStore = ChartDataStore()
        val first = firstStore.addXy("signal", xyData((0..20).map { ChartPoint(it, it) }))
        val second = secondStore.addXy("signal", xyData((0..20).map { ChartPoint(it, -it) }))
        val firstLayer = LineChartLayer("line", first)
        val secondLayer = LineChartLayer("line", second)
        val firstChart = resolveChart(ChartSpec(listOf(firstLayer)), firstStore.snapshot).requireResolved()
        val secondChart = resolveChart(ChartSpec(listOf(secondLayer)), secondStore.snapshot).requireResolved()
        val cache = LineDecimationCache()

        val cached = cache.get(firstChart, firstLayer, ChartRange(0.0, 20.0), ChartScale.Linear, 2)
        assertSame(cached, cache.get(firstChart, firstLayer, ChartRange(0.0, 20.0), ChartScale.Linear, 2))
        assertTrue(cached !== cache.get(secondChart, secondLayer, ChartRange(0.0, 20.0), ChartScale.Linear, 2))
        firstStore.append(first, listOf(ChartPoint(21, 21)))
        val updated = resolveChart(ChartSpec(listOf(firstLayer)), firstStore.snapshot).requireResolved()
        assertTrue(cached !== cache.get(updated, firstLayer, ChartRange(0.0, 21.0), ChartScale.Linear, 2))
    }

    @Test
    fun rollingWindowKeepsRetainedSelectionAndEvictsRemovedSample() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))))
        val layer = LineChartLayer("line", key)
        val first = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        val retained = ChartHit.Point("line", key, first.xySnapshot(layer).generation, first.xy(layer).sampleIdAt(1))
        val removed = ChartHit.Point("line", key, first.xySnapshot(layer).generation, first.xy(layer).sampleIdAt(0))

        store.append(key, listOf(ChartPoint(2, 2)), maxPoints = 2)
        val rolling = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        assertTrue(rolling.containsHit(retained))
        assertFalse(rolling.containsHit(removed))
        val state = ChartState(null)
        state.selection = setOf(retained, removed)
        state.hovered = removed
        state.update(ChartResolution.Valid(rolling))
        assertEquals(setOf(retained), state.selection)
        assertEquals(null, state.hovered)
    }
}
