package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class BarWidthSummaryTest {
    @Test
    fun emptySingletonAndDuplicateXMatchAutomaticBarWidth() {
        val pointSets = listOf(
            emptyList(),
            listOf(ChartPoint(1.0, 2.0)),
            listOf(ChartPoint(1.0, 0.0), ChartPoint(1.0, 1.0), ChartPoint(3.0, 2.0), ChartPoint(3.0, 3.0)),
            listOf(ChartPoint(4.0, 0.0), ChartPoint(4.0, 1.0)),
        )

        pointSets.forEach { points ->
            assertMatchesAutomaticBarWidth(xyData(points))
        }
    }

    @Test
    fun interBlockMinimumGapIsIncluded() {
        val points = List(1024) { index ->
            val x = if (index < 512) index * 2.0 else index * 2.0 - 1.75
            ChartPoint(x, index.toDouble())
        }
        val data = xyData(points)

        assertEquals(0.25 * 0.8, data.suggestedBarWidth)
        assertMatchesAutomaticBarWidth(data)
    }

    @Test
    fun rollingPartialHeadDropsOldMinimumAndPreservesSnapshotAndSampleIds() {
        val initialPoints = List(1024) { index ->
            val x = when (index) {
                0 -> 0.0
                1 -> 0.25
                else -> index + 0.25
            }
            ChartPoint(x, index.toDouble())
        }
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(initialPoints))
        val before = store.snapshot
        val oldData = before.require(key).data
        assertMatchesAutomaticBarWidth(oldData)

        val appendedPoint = ChartPoint(1024.25, 1024.0)
        store.append(key, listOf(appendedPoint), maxPoints = 1024)

        val current = store.snapshot.require(key).data
        assertEquals(0.8, current.suggestedBarWidth)
        assertMatchesAutomaticBarWidth(current)
        assertEquals(initialPoints.drop(1) + appendedPoint, current.points)
        assertEquals((1L..1024L).toList(), (0 until current.size).map(current::sampleIdAt))

        assertEquals(initialPoints, oldData.points)
        assertEquals((0L until 1024L).toList(), (0 until oldData.size).map(oldData::sampleIdAt))
        assertEquals(0.25 * 0.8, oldData.suggestedBarWidth)
        assertMatchesAutomaticBarWidth(oldData)
    }

    @Test
    fun unsortedDataUsesAutomaticBarWidthFallback() {
        val data = xyData(
            listOf(
                ChartPoint(0.0, 0.0),
                ChartPoint(3.0, 1.0),
                ChartPoint(1.0, 2.0),
                ChartPoint(2.0, 3.0),
            ),
        )

        assertFalse(data.sortedByX)
        assertMatchesAutomaticBarWidth(data)
    }

    @Test
    fun overflowingFiniteEndpointsKeepPositiveInfinityGap() {
        val points = List(513) { index ->
            ChartPoint(if (index < 512) -Double.MAX_VALUE else Double.MAX_VALUE, index.toDouble())
        }
        val data = xyData(points)

        assertEquals(Double.POSITIVE_INFINITY, automaticBarWidth(points))
        assertEquals(automaticBarWidth(points), data.suggestedBarWidth)
    }
}

private fun assertMatchesAutomaticBarWidth(data: XyData) {
    assertEquals(automaticBarWidth(data.points), data.suggestedBarWidth)
}
