package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class ChartDataCompositionTest {
    @Test
    fun independentOwnersKeepOriginalKeysEntriesPayloadAndMetadata() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val line = a.addXy("signal", xyData(listOf(ChartPoint(1, 2), ChartPoint(2, 3))))
        val otherLine = b.addXy("signal", xyData(listOf(ChartPoint(1, 8))))
        val grid = b.addGrid("signal", gridData(listOf(1.0), listOf(2.0), listOf(listOf(3.0))))
        val beforeA = a.snapshot
        val beforeB = b.snapshot

        assertNull(beforeA[otherLine])
        assertNull(beforeB[line])
        val combined = composeChartSnapshots(beforeA, beforeB)

        assertSame(beforeA.require(line), combined.require(line))
        assertSame(beforeB.require(otherLine), combined.require(otherLine))
        assertSame(beforeB.require(grid), combined.require(grid))
        assertSame(line, combined.require(line).key)
        assertSame(beforeA.require(line).data, combined.require(line).data)
        assertSame(beforeA.require(line).data.bounds, combined.require(line).data.bounds)
        assertSame(beforeB.require(grid).data.z, combined.require(grid).data.z)
        val layers = listOf(LineChartLayer("a", line), LineChartLayer("b", otherLine), HeatmapChartLayer("grid", grid))
        val resolved = resolveChart(ChartSpec(layers), combined).requireResolved()
        assertSame(line, (resolved.spec.layers[0] as LineChartLayer).data)
        assertSame(beforeA.require(line), resolved.xySnapshot(layers[0] as LineChartLayer))
    }

    @Test
    fun nestedCompositionDeduplicatesTheSameSnapshotAndRejectsConflictingVersions() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val key = a.addXy("a", xyData(listOf(ChartPoint(0, 0))))
        val grid = b.addGrid("b", gridData(listOf(0.0), listOf(0.0), listOf(listOf(1.0))))
        val old = a.snapshot
        val combined = composeChartSnapshots(old, b.snapshot)
        val nested = composeChartSnapshots(combined, old)
        assertSame(old.require(key), nested.require(key))
        assertSame(b.snapshot.require(grid), nested.require(grid))

        a.append(key, listOf(ChartPoint(1, 1)))
        assertFailsWith<IllegalArgumentException> { composeChartSnapshots(combined, a.snapshot) }
        assertEquals(1, combined.require(key).data.size)
    }

    @Test
    fun unknownKeysAndEmptyContextsDoNotResolveByName() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val key = a.addXy("signal", xyData(emptyList()))
        val foreign = b.addXy("signal", xyData(emptyList()))
        val combined = composeChartSnapshots(a.snapshot)
        assertSame(a.snapshot, combined)
        assertNull(combined[foreign])
        assertNull(composeChartSnapshots()[key])
        assertFailsWith<NoSuchElementException> { combined.require(foreign) }
    }
}
