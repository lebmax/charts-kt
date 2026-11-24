package space.kscience.maps.charts

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ChartDataSequenceTest {
    @Test
    fun rollingUpdatesMatchListModelAndPreservePreviousSnapshots() {
        for (explicitIds in listOf(false, true)) {
            val random = Random(42)
            val points = listOf(ChartPoint(0, 1), ChartPoint(1, 2), ChartPoint(2, 3))
            val ids = if (explicitIds) listOf(-4L, 90L, 1L) else listOf(0L, 1L, 2L)
            val data = xyData(points).let { owned ->
                if (explicitIds) object : XyData by owned {
                    override fun sampleIdAt(index: Int): Long = ids[index]
                } else owned
            }
            val store = ChartDataStore()
            val key = store.addXy("signal", data)
            val generation = store.snapshot.require(key).generation
            var expected = points.zip(ids)
            var nextId = ids.max() + 1L

            repeat(96) { step ->
                val batch = List(random.nextInt(0, 8)) {
                    ChartPoint(random.nextInt(-5, 6), random.nextInt(-20, 21))
                }
                val limit = when (step % 4) {
                    0 -> 1
                    1 -> null
                    2 -> 3
                    else -> 20
                }
                val previous = store.snapshot
                val previousExpected = expected
                if (batch.isNotEmpty()) {
                    val combined = expected + batch.map { it to nextId++ }
                    expected = if (limit == null) combined else combined.takeLast(limit)
                }

                assertEquals(batch.isNotEmpty(), store.append(key, batch, limit))

                val current = store.snapshot.require(key)
                val expectedPoints = expected.map { it.first }
                assertEquals(expectedPoints, current.data.points)
                assertEquals(
                    expected.map { it.second },
                    List(current.data.size) { current.data.sampleIdAt(it) },
                )
                expected.forEachIndexed { index, sample ->
                    assertEquals(index, current.data.indexOfSample(sample.second))
                }
                assertEquals(-1, current.data.indexOfSample(Long.MIN_VALUE))
                assertEquals(-1, current.data.indexOfSample(Long.MAX_VALUE))
                assertEquals(ChartBounds.from(expectedPoints), current.data.bounds)
                assertEquals(
                    expectedPoints.zipWithNext().all { (left, right) -> left.x <= right.x },
                    current.data.sortedByX,
                )
                assertEquals(generation, current.generation)
                assertEquals(previousExpected.map { it.first }, previous.require(key).data.points)
                assertEquals(
                    previousExpected.map { it.second },
                    List(previousExpected.size) { previous.require(key).data.sampleIdAt(it) },
                )
                assertEquals(previous.revision + if (batch.isEmpty()) 0L else 1L, store.snapshot.revision)
            }
        }
    }

    @Test
    fun idLimitIncludesDiscardedIncomingSamplesAndNeverWraps() {
        val store = ChartDataStore()
        val input = object : XyData by xyData(listOf(ChartPoint(0, 0))) {
            override fun sampleIdAt(index: Int): Long = Long.MAX_VALUE - 3L
        }
        val key = store.addXy("terminal", input)
        val original = store.snapshot

        assertFailsWith<IllegalArgumentException> {
            store.append(key, List(4) { ChartPoint(it, it) }, maxPoints = 1)
        }
        assertSame(original, store.snapshot)

        store.append(key, List(3) { ChartPoint(it, it) }, maxPoints = 1)
        val last = store.snapshot
        assertEquals(listOf(ChartPoint(2, 2)), last.require(key).data.points)
        assertEquals(Long.MAX_VALUE, last.require(key).data.sampleIdAt(0))
        assertEquals(0, last.require(key).data.indexOfSample(Long.MAX_VALUE))
        assertFailsWith<IllegalArgumentException> { store.append(key, listOf(ChartPoint(3, 3))) }
        assertSame(last, store.snapshot)
        assertEquals(Long.MAX_VALUE - 3L, original.require(key).data.sampleIdAt(0))
    }
}
