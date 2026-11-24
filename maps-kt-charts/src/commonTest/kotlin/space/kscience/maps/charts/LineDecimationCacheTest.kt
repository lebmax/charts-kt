package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertFailsWith

class LineDecimationCacheTest {
    @Test
    fun invalidPixelWidthsRemainRejectedForWholeRangeResults() {
        for (points in listOf(listOf(ChartPoint(0, 1), ChartPoint(1, 2)), listOf(ChartPoint(1, 2), ChartPoint(0, 1)))) {
            val store = ChartDataStore()
            val key = store.addXy("data", xyData(points))
            val layer = LineChartLayer("line", key)
            val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
            for (width in listOf(0, -1)) {
                assertFailsWith<IllegalArgumentException> {
                    LineDecimationCache().get(chart, layer, ChartRange(0.0, 1.0), ChartScale.Linear, width)
                }
            }
        }
    }

    @Test
    fun hitsPromoteEntriesWithoutChangingBoundedEviction() {
        val store = ChartDataStore()
        val data = store.addXy("signal", xyData(List(1000) { ChartPoint(it, it % 17) }))
        val layer = LineChartLayer("line", data)
        val chart = resolveChart(ChartSpec(listOf(layer)), store.snapshot).requireResolved()
        val cache = LineDecimationCache(2)
        val firstRange = ChartRange(0.0, 300.0)
        val secondRange = ChartRange(300.0, 600.0)
        val thirdRange = ChartRange(600.0, 999.0)
        fun get(range: ChartRange) = cache.get(chart, layer, range, ChartScale.Linear, 10)

        val first = get(firstRange)
        val second = get(secondRange)
        assertSame(first, get(firstRange))
        get(thirdRange)
        assertSame(first, get(firstRange))
        val recomputed = get(secondRange)
        assertNotSame(second, recomputed)
        assertEquals(second, recomputed)
        assertEquals(decimateLineIndices(chart.xy(layer), LineDecimationRequest(secondRange, 10)), recomputed)
    }

    @Test
    fun wholeUnsortedRangesRemainBoundToTheirDatasetRevision() {
        val store = ChartDataStore()
        val first = store.addXy("first", xyData(listOf(ChartPoint(2, 1), ChartPoint(0, 3), ChartPoint(1, 2))))
        val second = store.addXy("second", xyData(listOf(ChartPoint(2, 4), ChartPoint(0, 2), ChartPoint(1, 1))))
        val firstLayer = LineChartLayer("first", first)
        val secondLayer = LineChartLayer("second", second)
        val spec = ChartSpec(listOf(firstLayer, secondLayer))
        val old = resolveChart(spec, store.snapshot).requireResolved()
        val range = ChartRange(0.0, 2.0)
        val cache = LineDecimationCache()
        val oldIndices = cache.get(old, firstLayer, range, ChartScale.Linear, 1)
        assertSame(oldIndices, cache.get(old, firstLayer, range, ChartScale.Linear, 1))
        assertNotSame(oldIndices, cache.get(old, secondLayer, range, ChartScale.Linear, 1))
        store.append(first, listOf(ChartPoint(3, 0)))
        val next = resolveChart(spec, store.snapshot).requireResolved()
        assertEquals(listOf(0, 1, 2, 3), cache.get(next, firstLayer, range, ChartScale.Linear, 1))
        assertEquals(listOf(0, 1, 2), oldIndices)
        assertSame(oldIndices, cache.get(old, firstLayer, range, ChartScale.Linear, 1))
    }

    @Test
    fun cacheEntriesAreIsolatedByComposedSourceIdentity() {
        val store = ChartDataStore()
        val keyA = store.addXy("shared", xyData(List(1000) { ChartPoint(it, it % 17) }))
        val companion = ChartDataStore()
        val source1 = composeChartDataSources(store, companion)
        val source2 = composeChartDataSources(store, companion)
        val snapshot1 = source1.snapshot
        val snapshot2 = source2.snapshot

        assertNotSame(snapshot1.sourceIdentity, snapshot2.sourceIdentity)
        val dataset1 = snapshot1.require(keyA)
        val dataset2 = snapshot2.require(keyA)
        assertSame(dataset1, dataset2)
        assertEquals(dataset1.generation, dataset2.generation)
        assertEquals(dataset1.revision, dataset2.revision)
        assertSame(dataset1.data, dataset2.data)

        val layer = LineChartLayer("line", keyA)
        val spec = ChartSpec(listOf(layer))
        val chart1 = resolveChart(spec, snapshot1).requireResolved()
        val chart2 = resolveChart(spec, snapshot2).requireResolved()
        val viewport = ChartRange(100.0, 600.0)
        val scale = ChartScale.Linear
        val pixelWidth = 10
        val cache = LineDecimationCache()

        val indices1 = cache.get(chart1, layer, viewport, scale, pixelWidth)
        assertSame(indices1, cache.get(chart1, layer, viewport, scale, pixelWidth))
        val indices2 = cache.get(chart2, layer, viewport, scale, pixelWidth)
        assertNotSame(indices1, indices2)
        assertEquals(indices1, indices2)
        assertSame(indices1, cache.get(chart1, layer, viewport, scale, pixelWidth))
    }
}
