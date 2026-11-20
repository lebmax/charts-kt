package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LineDecimationTest {
    @Test
    fun preservesBoundariesAndBucketExtrema() {
        val points = (0..100).map { index ->
            ChartPoint(index, when (index) {
                25 -> 100
                75 -> -100
                else -> index % 7
            })
        }
        val result = decimateLine(
            points,
            LineDecimationRequest(ChartRange(20.0, 80.0), pixelWidth = 4, maxOutputPoints = 10),
        )

        assertTrue(result.size <= 10)
        assertEquals(19.0, result.first().x)
        assertEquals(81.0, result.last().x)
        assertTrue(result.any { it.y == 100.0 })
        assertTrue(result.any { it.y == -100.0 })
        assertEquals(result.sortedBy { it.x }, result)
    }

    @Test
    fun returnsOriginalUnsortedSeries() {
        val points = listOf(ChartPoint(2, 0), ChartPoint(1, 1), ChartPoint(3, 2), ChartPoint(4, 3), ChartPoint(5, 4))
        val result = decimateLine(
            points,
            LineDecimationRequest(ChartRange(0.0, 5.0), pixelWidth = 2, maxOutputPoints = 4),
        )

        assertSame(points, result)
    }

    @Test
    fun doesNotMutateSourceAndHandlesZeroSpan() {
        val points = (0..20).map { ChartPoint(1.0, it.toDouble()) }
        val snapshot = points.toList()
        val result = decimateLine(
            points,
            LineDecimationRequest(ChartRange(1.0, 1.0), pixelWidth = 2, maxOutputPoints = 4),
        )

        assertEquals(snapshot, points)
        assertTrue(result.size <= 4)
        assertEquals(0.0, result.minOf { it.y })
        assertEquals(20.0, result.maxOf { it.y })
    }

    @Test
    fun duplicateXCoordinatesKeepBucketExtrema() {
        val points = (0..20).flatMap { x ->
            listOf(ChartPoint(x, x.toDouble()), ChartPoint(x, -x.toDouble()))
        }

        val result = decimateLine(
            points,
            LineDecimationRequest(ChartRange(5.0, 15.0), pixelWidth = 3, maxOutputPoints = 8),
        )

        assertTrue(result.size <= 8)
        assertTrue(result.zipWithNext().all { (left, right) -> left.x <= right.x })
        assertTrue(result.any { it.y >= 15.0 })
        assertTrue(result.any { it.y <= -15.0 })
    }

    @Test
    fun indexResultPreservesSourceSampleIdentity() {
        val data = xyData((0..100).map { ChartPoint(it, if (it == 50) 100.0 else 0.0) })
        val indices = decimateLineIndices(data, LineDecimationRequest(ChartRange(0.0, 100.0), pixelWidth = 4, maxOutputPoints = 10))

        assertTrue(indices.contains(50))
        assertEquals(indices.sorted(), indices)
        assertEquals(data.sampleIdAt(50), data.sampleIdAt(indices.first { it == 50 }))
    }
}
