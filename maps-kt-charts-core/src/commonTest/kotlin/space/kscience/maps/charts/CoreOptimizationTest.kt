package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoreOptimizationTest {
    @Test
    fun severalRollingLimitsKeepTheSequentiallyRetainedWindow() {
        val store = ChartDataStore()
        val key = store.addXy(
            "signal",
            xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))),
        )

        store.update {
            append(key, listOf(ChartPoint(2, 2), ChartPoint(3, 3)), maxPoints = 3)
            append(key, listOf(ChartPoint(4, 4), ChartPoint(5, 5)), maxPoints = 2)
            append(key, listOf(ChartPoint(6, 6)), maxPoints = 4)
        }

        val result = store.snapshot.require(key).data
        assertEquals(listOf(4.0, 5.0, 6.0), result.points.map { it.x })
        assertEquals(listOf(4L, 5L, 6L), (0 until result.size).map(result::sampleIdAt))
    }

    @Test
    fun explicitSampleIdsReachLongMaximumWithoutReusingAnIssuedId() {
        val ids = longArrayOf(Long.MAX_VALUE - 1)
        val base = xyData(listOf(ChartPoint(0.0, 0.0)))
        val explicit = object : XyData by base {
            override fun sampleIdAt(index: Int): Long = ids[index]
        }
        val store = ChartDataStore()
        val key = store.addXy("signal", explicit)

        store.append(key, listOf(ChartPoint(1.0, 1.0)))

        val data = store.snapshot.require(key).data
        assertEquals(listOf(Long.MAX_VALUE - 1, Long.MAX_VALUE), (0 until data.size).map(data::sampleIdAt))
        assertEquals(0, data.indexOfSample(Long.MAX_VALUE - 1))
        assertEquals(1, data.indexOfSample(Long.MAX_VALUE))
    }

    @Test
    fun explicitSampleIdExhaustionDoesNotPublishAnInvalidSnapshot() {
        val ids = longArrayOf(Long.MAX_VALUE)
        val base = xyData(listOf(ChartPoint(0.0, 0.0)))
        val explicit = object : XyData by base {
            override fun sampleIdAt(index: Int): Long = ids[index]
        }
        val store = ChartDataStore()
        val key = store.addXy("signal", explicit)
        val before = store.snapshot
        assertEquals(Long.MAX_VALUE, before.require(key).data.sampleIdAt(0))

        assertFailsWith<IllegalArgumentException> {
            store.append(key, listOf(ChartPoint(1.0, 1.0)))
        }

        assertSame(before, store.snapshot)
    }

    @Test
    fun automaticBarWidthUsesTheSmallestPositiveSpacingForSortedAndUnsortedInputs() {
        val sorted = listOf(
            ChartPoint(0.0, 1.0),
            ChartPoint(2.0, 1.0),
            ChartPoint(2.0, 2.0),
            ChartPoint(5.0, 1.0),
        )
        val unsorted = listOf(sorted[2], sorted[0], sorted[3], sorted[1])

        assertEquals(1.6, automaticBarWidth(sorted))
        assertEquals(1.6, automaticBarWidth(unsorted))
        assertEquals(1.6, xyData(sorted).suggestedBarWidth)
    }

    @Test
    fun automaticBarWidthPreservesOverflowForFiniteFarApartCenters() {
        assertEquals(
            Double.POSITIVE_INFINITY,
            automaticBarWidth(listOf(ChartPoint(-Double.MAX_VALUE, 1.0), ChartPoint(Double.MAX_VALUE, 1.0))),
        )
    }

    @Test
    fun validatedGridAxesProduceCenterBasedBounds() {
        val data = ChartDataStore()
        val key = data.addGrid(
            "heat",
            gridData(
                x = listOf(10.0, 14.0, 20.0),
                y = listOf(-2.0, 3.0),
                z = listOf(listOf(1.0, null, 3.0), listOf(4.0, 5.0, null)),
            ),
        )

        val resolved = resolveChart(chart { heatmap("heat", key) }, data.snapshot).requireResolved()

        assertEquals(ChartRange(8.0, 23.0), resolved.dataBounds!!.x)
        assertEquals(ChartRange(-4.5, 5.5), resolved.dataBounds!!.y)
    }

    @Test
    fun viewsResolveTheCurrentSharedRevisionAfterAnotherDatasetChanges() {
        val data = ChartDataStore()
        val signal = data.addXy("signal", xyData(listOf(ChartPoint(0.0, 1.0))))
        val other = data.addXy("other", xyData(emptyList()))
        val spec = chart { line("signal", signal) }
        val first = ChartStore(spec, data)
        val second = ChartStore(spec, data)

        val before = first.resolve().requireResolved()
        data.append(other, listOf(ChartPoint(10.0, 20.0)))
        val afterFirst = first.resolve().requireResolved()
        val afterSecond = second.resolve().requireResolved()

        assertTrue(afterFirst.dataRevision > before.dataRevision)
        assertEquals(data.snapshot.revision, afterFirst.dataRevision)
        assertEquals(afterFirst.dataRevision, afterSecond.dataRevision)
        assertSame(afterFirst.xySnapshot(spec.layers.single() as XYChartLayer), afterSecond.xySnapshot(spec.layers.single() as XYChartLayer))
    }
}
