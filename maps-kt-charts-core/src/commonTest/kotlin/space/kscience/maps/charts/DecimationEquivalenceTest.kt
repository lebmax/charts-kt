package space.kscience.maps.charts

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DecimationEquivalenceTest {
    @Test
    fun preservesNeighborsAroundDuplicateViewportBoundaries() {
        val points = (0..99).flatMap { x ->
            val point = ChartPoint(x.toDouble(), (x % 9).toDouble())
            if (x == 20 || x == 80) listOf(point, point) else listOf(point)
        }
        val data = xyData(points)
        val request = LineDecimationRequest(ChartRange(20.0, 80.0), pixelWidth = 4, maxOutputPoints = 10)

        assertMatchesBaseline(data, request)
        val indices = decimateLineIndices(data, request)
        assertEquals(19, indices.first())
        assertEquals(83, indices.last())
    }

    @Test
    fun retainsFirstBucketExtremaOnTies() {
        val data = xyData((0..99).map { index ->
            val y = when (index) {
                10, 11 -> 100.0
                20, 21 -> -100.0
                else -> 0.0
            }
            ChartPoint(index.toDouble(), y)
        })
        val request = LineDecimationRequest(ChartRange(0.0, 99.0), pixelWidth = 4, maxOutputPoints = 10)

        assertMatchesBaseline(data, request)
        val indices = decimateLineIndices(data, request)
        assertTrue(10 in indices)
        assertFalse(11 in indices)
        assertTrue(20 in indices)
        assertFalse(21 in indices)
    }

    @Test
    fun keepsZeroSpanSelectionAndFirstTiedExtrema() {
        val data = xyData((0..99).map { index ->
            val y = when (index) {
                20, 21 -> -10.0
                40, 41 -> 10.0
                else -> 0.0
            }
            ChartPoint(5.0, y)
        })
        val request = LineDecimationRequest(ChartRange(5.0, 5.0), pixelWidth = 4, maxOutputPoints = 8)

        assertMatchesBaseline(data, request)
        assertEquals(listOf(0, 20, 40, 99), decimateLineIndices(data, request))
    }

    @Test
    fun returnsAllIndicesForUnsortedData() {
        val points = (0..99).map { index -> ChartPoint(index.toDouble(), index.toDouble()) }
            .toMutableList()
            .apply {
                this[50] = ChartPoint(51.0, 50.0)
                this[51] = ChartPoint(50.0, 51.0)
            }
        val data = xyData(points)
        val request = LineDecimationRequest(ChartRange(20.0, 80.0), pixelWidth = 4, maxOutputPoints = 8)

        assertFalse(data.sortedByX)
        assertMatchesBaseline(data, request)
        assertEquals((0 until data.size).toList(), decimateLineIndices(data, request))
    }

    @Test
    fun matchesBaselineForDeterministicRandomDuplicateXSeries() {
        for (seed in listOf(1, 7, 0x5EED, 0xC0FFEE)) {
            val random = Random(seed)
            var x = -200.0
            val points = (0 until 512).map { index ->
                x += random.nextInt(0, 4).toDouble()
                val y = when (index) {
                    100, 101 -> 1_000.0
                    300, 301 -> -1_000.0
                    else -> random.nextInt(-12, 13).toDouble()
                }
                ChartPoint(x, y)
            }
            val data = xyData(points)
            val request = LineDecimationRequest(
                ChartRange(points[40].x, points[470].x),
                pixelWidth = 5,
                maxOutputPoints = 12 + random.nextInt(0, 13),
            )

            assertMatchesBaseline(data, request, "seed=$seed")
        }
    }

    private fun assertMatchesBaseline(data: XyData, request: LineDecimationRequest, message: String = "") {
        assertEquals(baselineDecimateLineIndices(data, request), decimateLineIndices(data, request), message)
    }

    private fun baselineDecimateLineIndices(data: XyData, request: LineDecimationRequest): List<Int> {
        if (data.size <= request.maxOutputPoints || !data.sortedByX) return (0 until data.size).toList()

        var firstVisible = baselineLowerBound(data, request.viewportX.min)
        if (firstVisible == data.size) firstVisible = data.size - 1
        var lastVisible = baselineUpperBound(data, request.viewportX.max)
        if (lastVisible < 0) lastVisible = 0
        val start = (firstVisible - 1).coerceAtLeast(0)
        val end = (lastVisible + 1).coerceAtMost(data.size - 1)
        if (start > end) return emptyList()

        val windowSize = end - start + 1
        if (windowSize <= request.maxOutputPoints) return (start..end).toList()

        val span = request.viewportX.span
        if (span == 0.0) {
            return listOf(
                start,
                (start..end).minBy(data::yAt),
                (start..end).maxBy(data::yAt),
                end,
            ).distinct().sorted()
        }

        val bucketCount = ((request.maxOutputPoints - 2) / 2).coerceAtLeast(1)
        val minIndices = IntArray(bucketCount) { -1 }
        val maxIndices = IntArray(bucketCount) { -1 }
        for (index in start..end) {
            val normalized = ((data.xAt(index) - request.viewportX.min) / span).coerceIn(0.0, 0.999999999)
            val bucket = (normalized * bucketCount).toInt().coerceIn(0, bucketCount - 1)
            if (minIndices[bucket] == -1 || data.yAt(index) < data.yAt(minIndices[bucket])) minIndices[bucket] = index
            if (maxIndices[bucket] == -1 || data.yAt(index) > data.yAt(maxIndices[bucket])) maxIndices[bucket] = index
        }

        val selected = mutableSetOf(start, end)
        minIndices.filter { it >= 0 }.forEach(selected::add)
        maxIndices.filter { it >= 0 }.forEach(selected::add)
        return selected.sorted()
    }

    private fun baselineLowerBound(data: XyData, value: Double): Int {
        var low = 0
        var high = data.size
        while (low < high) {
            val middle = (low + high) / 2
            if (data.xAt(middle) < value) low = middle + 1 else high = middle
        }
        return low
    }

    private fun baselineUpperBound(data: XyData, value: Double): Int {
        var low = 0
        var high = data.size
        while (low < high) {
            val middle = (low + high) / 2
            if (data.xAt(middle) <= value) low = middle + 1 else high = middle
        }
        return low - 1
    }
}
