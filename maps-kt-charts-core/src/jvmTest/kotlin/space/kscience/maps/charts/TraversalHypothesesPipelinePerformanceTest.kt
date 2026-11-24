package space.kscience.maps.charts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import space.kscience.maps.charts.benchmarks.ChartBenchmark

class TraversalHypothesesPipelinePerformanceTest {
    @Test
    fun traversalScenarios() {
        if (!ChartBenchmark.enabled) return

        val largePoints = benchmarkPoints(LARGE_SIZE)
        val largeData = xyData(largePoints)
        val largeChecksum = indexedChecksum(largeData)
        assertEquals(largePoints, largeData.points)
        assertEquals(largeChecksum, iteratorChecksum(largeData.points.iterator()))

        val controlPoints = benchmarkPoints(CONTROL_SIZE)
        val controlData = xyData(controlPoints)
        assertEquals(indexedChecksum(controlData), iteratorChecksum(controlData.points.iterator()))

        val suffixStart = LARGE_SIZE / 2
        val suffixChecksum = indexedChecksum(largeData, suffixStart)
        val suffixIterator = largeData.points.listIterator(suffixStart)
        assertEquals(largePoints.drop(suffixStart), suffixIterator.asSequence().toList())
        assertEquals(suffixChecksum, iteratorChecksum(largeData.points.listIterator(suffixStart)))

        val endIterator = largeData.points.listIterator(largeData.size)
        assertEquals(LARGE_SIZE, endIterator.nextIndex())
        assertFalse(endIterator.hasNext())
        assertTrue(endIterator.hasPrevious())
        assertEquals(largePoints.last(), endIterator.previous())
        assertEquals(largePoints.last(), endIterator.next())
        assertFalse(endIterator.hasNext())

        val smallPoints = benchmarkPoints(SMALL_SIZE)
        val smallData = xyData(smallPoints)
        val smallChecksum = indexedChecksum(smallData)
        assertEquals(smallChecksum, iteratorChecksum(smallData.points.iterator()))
        assertEquals(smallChecksum * SMALL_BATCH, smallIteratorBatchChecksum(smallData))

        ChartBenchmark.measure("traversal.indexed.n$LARGE_SIZE") {
            ChartBenchmark.consume(indexedChecksum(largeData))
        }
        ChartBenchmark.measure("traversal.iterator.n$LARGE_SIZE") {
            ChartBenchmark.consume(iteratorChecksum(largeData.points.iterator()))
        }
        ChartBenchmark.measure("traversal.iterator.n$CONTROL_SIZE.control") {
            ChartBenchmark.consume(iteratorChecksum(controlData.points.iterator()))
        }
        ChartBenchmark.measure("traversal.listIterator.seekSuffix.start$suffixStart.n$LARGE_SIZE") {
            ChartBenchmark.consume(iteratorChecksum(largeData.points.listIterator(suffixStart)))
        }
        ChartBenchmark.measure("traversal.listIterator.seekEnd.emptySuffix.n$LARGE_SIZE.control") {
            val iterator = largeData.points.listIterator(largeData.size)
            ChartBenchmark.consume(iterator.nextIndex() + if (iterator.hasNext()) 1 else 0)
        }
        ChartBenchmark.measure("traversal.iterator.batch$SMALL_BATCH.n$SMALL_SIZE.p95_batch") {
            ChartBenchmark.consume(smallIteratorBatchChecksum(smallData))
        }
    }
}

private fun benchmarkPoints(size: Int): List<ChartPoint> =
    List(size) { index -> ChartPoint(index.toDouble(), (index % 37 - 18).toDouble()) }

private fun indexedChecksum(data: XyData, start: Int = 0): Double {
    var checksum = 0.0
    for (index in start until data.size) {
        checksum += data.xAt(index) + data.yAt(index)
    }
    return checksum
}

private fun iteratorChecksum(iterator: Iterator<ChartPoint>): Double {
    var checksum = 0.0
    while (iterator.hasNext()) {
        val point = iterator.next()
        checksum += point.x + point.y
    }
    return checksum
}

private fun smallIteratorBatchChecksum(data: XyData): Double {
    var checksum = 0.0
    repeat(SMALL_BATCH) {
        checksum += iteratorChecksum(data.points.iterator())
    }
    return checksum
}

private const val LARGE_SIZE = 100_000
private const val CONTROL_SIZE = 600
private const val SMALL_SIZE = 16
private const val SMALL_BATCH = 16
