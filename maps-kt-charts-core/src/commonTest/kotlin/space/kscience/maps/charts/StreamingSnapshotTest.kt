package space.kscience.maps.charts

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StreamingSnapshotTest {
    @Test
    fun retainedSnapshotsStayStableAcrossAppendAndRollingBoundaries() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))
        val expected = mutableListOf<ExpectedSample>()
        val retainedSnapshots = mutableListOf<RetainedSnapshot>()
        var nextSampleId = 0L

        for (boundary in listOf(255, 256, 257, 1023, 1024, 1025)) {
            val batch = (nextSampleId until boundary.toLong()).map(::pointForId)
            store.append(key, batch)
            nextSampleId = appendExpected(expected, batch, null, nextSampleId)

            val snapshot = store.snapshot
            assertDataMatches(snapshot.require(key).data, expected)
            retainedSnapshots += RetainedSnapshot(snapshot, expected.toList())
        }

        repeat(36) { step ->
            val batchSize = 9 + step % 17
            val batch = List(batchSize) { offset -> pointForId(nextSampleId + offset) }
            store.append(key, batch, maxPoints = 1025)
            nextSampleId = appendExpected(expected, batch, 1025, nextSampleId)
        }

        val trimBatch = List(769) { offset -> pointForId(nextSampleId + offset) }
        store.append(key, trimBatch, maxPoints = 257)
        nextSampleId = appendExpected(expected, trimBatch, 257, nextSampleId)

        val refillBatch = List(768) { offset -> pointForId(nextSampleId + offset) }
        store.append(key, refillBatch, maxPoints = 1025)
        nextSampleId = appendExpected(expected, refillBatch, 1025, nextSampleId)

        repeat(24) { step ->
            val batchSize = 13 + step % 23
            val batch = List(batchSize) { offset -> pointForId(nextSampleId + offset) }
            store.append(key, batch, maxPoints = 1025)
            nextSampleId = appendExpected(expected, batch, 1025, nextSampleId)
        }

        retainedSnapshots.forEach { retained ->
            assertDataMatches(retained.snapshot.require(key).data, retained.samples)
        }
        assertDataMatches(store.snapshot.require(key).data, expected)
    }

    @Test
    fun appendOperationsInOneTransactionApplyEachRollingLimitInOrder() {
        val store = ChartDataStore()
        val initialPoints = (0..3).map { ChartPoint(it, it * 10) }
        val key = store.addXy("signal", xyData(initialPoints))
        val before = store.snapshot

        assertTrue(
            store.update {
                append(key, listOf(ChartPoint(4, 40), ChartPoint(5, 50)), maxPoints = 3)
                append(key, listOf(ChartPoint(6, 60), ChartPoint(7, 70)), maxPoints = 4)
                append(key, listOf(ChartPoint(8, 80)), maxPoints = 2)
            },
        )

        assertEquals(before.revision + 1L, store.snapshot.revision)
        assertDataMatches(
            store.snapshot.require(key).data,
            listOf(ExpectedSample(ChartPoint(7, 70), 7L), ExpectedSample(ChartPoint(8, 80), 8L)),
        )
        assertDataMatches(
            before.require(key).data,
            initialPoints.mapIndexed { index, point -> ExpectedSample(point, index.toLong()) },
        )
    }

    @Test
    fun batchLargerThanTheRollingWindowKeepsItsTailAndGeneratedIds() {
        val store = ChartDataStore()
        val initialPoints = (0 until 7).map { ChartPoint(it, -it) }
        val key = store.addXy("signal", xyData(initialPoints))
        val before = store.snapshot
        val batch = (0 until 4096).map { index ->
            ChartPoint(index - 2048, index * 3)
        }
        val window = 13

        store.append(key, batch, maxPoints = window)

        val retained = batch.takeLast(window)
        val firstRetainedId = initialPoints.size.toLong() + batch.size - window
        assertDataMatches(
            store.snapshot.require(key).data,
            retained.mapIndexed { index, point -> ExpectedSample(point, firstRetainedId + index) },
        )
        assertDataMatches(
            before.require(key).data,
            initialPoints.mapIndexed { index, point -> ExpectedSample(point, index.toLong()) },
        )
    }

    @Test
    fun explicitNonContiguousSampleIdsSurviveUpdatesAndRolling() {
        val store = ChartDataStore()
        val initialPoints = listOf(ChartPoint(0, 10), ChartPoint(1, 20), ChartPoint(2, 30))
        val key = store.addXy("signal", explicitXyData(initialPoints, listOf(10L, 40L, 90L)))
        val initial = store.snapshot

        store.append(key, listOf(ChartPoint(3, 40)), maxPoints = 4)
        val afterFirstAppend = store.snapshot
        store.append(key, listOf(ChartPoint(4, 50), ChartPoint(5, 60)), maxPoints = 3)

        val current = store.snapshot.require(key).data
        assertDataMatches(
            current,
            listOf(
                ExpectedSample(ChartPoint(3, 40), 91L),
                ExpectedSample(ChartPoint(4, 50), 92L),
                ExpectedSample(ChartPoint(5, 60), 93L),
            ),
        )
        assertEquals(-1, current.indexOfSample(40L))
        assertDataMatches(
            afterFirstAppend.require(key).data,
            listOf(
                ExpectedSample(initialPoints[0], 10L),
                ExpectedSample(initialPoints[1], 40L),
                ExpectedSample(initialPoints[2], 90L),
                ExpectedSample(ChartPoint(3, 40), 91L),
            ),
        )
        assertDataMatches(
            initial.require(key).data,
            initialPoints.mapIndexed { index, point ->
                ExpectedSample(point, listOf(10L, 40L, 90L)[index])
            },
        )
    }

    @Test
    fun explicitNonContiguousSampleIdsRemainCorrectAcrossLargeRollingWindows() {
        val store = ChartDataStore()
        val initialPoints = (0 until 1100).map { index -> ChartPoint(index, -index) }
        val initialSamples = initialPoints.mapIndexed { index, point ->
            ExpectedSample(point, 100L + index * 3L)
        }
        val key = store.addXy(
            "large-signal",
            explicitXyData(initialPoints, initialSamples.map(ExpectedSample::sampleId)),
        )
        val initial = store.snapshot
        val expected = initialSamples.toMutableList()
        var nextSampleId = initialSamples.last().sampleId + 1L

        val firstBatch = List(80) { offset ->
            val index = initialPoints.size + offset
            ChartPoint(index, -index)
        }
        store.append(key, firstBatch, maxPoints = 1080)
        nextSampleId = appendExpected(expected, firstBatch, 1080, nextSampleId)
        val afterFirstAppend = store.snapshot
        val afterFirstExpected = expected.toList()

        val secondBatch = List(50) { offset ->
            val index = initialPoints.size + firstBatch.size + offset
            ChartPoint(index, -index)
        }
        store.append(key, secondBatch, maxPoints = 1050)
        nextSampleId = appendExpected(expected, secondBatch, 1050, nextSampleId)
        val afterSecondAppend = store.snapshot
        val afterSecondExpected = expected.toList()

        val thirdBatch = List(64) { offset ->
            val index = initialPoints.size + firstBatch.size + secondBatch.size + offset
            ChartPoint(index, -index)
        }
        store.append(key, thirdBatch, maxPoints = 1024)
        appendExpected(expected, thirdBatch, maxPoints = 1024, nextSampleId = nextSampleId)

        assertDataMatches(initial.require(key).data, initialSamples)
        assertDataMatches(afterFirstAppend.require(key).data, afterFirstExpected)
        assertDataMatches(afterSecondAppend.require(key).data, afterSecondExpected)
        assertDataMatches(store.snapshot.require(key).data, expected)
    }

    @Test
    fun explicitSampleIdOverflowRejectsAppendWithoutPublishingASnapshot() {
        val store = ChartDataStore()
        val points = listOf(ChartPoint(0, 0), ChartPoint(1, 1))
        val ids = listOf(Long.MAX_VALUE - 10L, Long.MAX_VALUE - 1L)
        val key = store.addXy("near-limit", explicitXyData(points, ids))
        val before = store.snapshot

        assertFailsWith<IllegalArgumentException> {
            store.append(key, listOf(ChartPoint(2, 2), ChartPoint(3, 3)))
        }

        assertSame(before, store.snapshot)
        assertDataMatches(
            store.snapshot.require(key).data,
            points.mapIndexed { index, point -> ExpectedSample(point, ids[index]) },
        )
    }

    @Test
    fun boundsAndSortednessReflectExpiredExtremaAndRemovedDisorderedPrefix() {
        val store = ChartDataStore()
        val initialPoints = listOf(
            ChartPoint(100, -1000),
            ChartPoint(-100, 1000),
            ChartPoint(1, 10),
            ChartPoint(2, 20),
        )
        val key = store.addXy("signal", xyData(initialPoints))
        val before = store.snapshot

        store.append(key, listOf(ChartPoint(3, 30)), maxPoints = 3)

        val retained = listOf(ChartPoint(1, 10), ChartPoint(2, 20), ChartPoint(3, 30))
        val data = store.snapshot.require(key).data
        assertDataMatches(
            data,
            listOf(
                ExpectedSample(retained[0], 2L),
                ExpectedSample(retained[1], 3L),
                ExpectedSample(retained[2], 4L),
            ),
        )
        assertEquals(ChartBounds(ChartRange(1.0, 3.0), ChartRange(10.0, 30.0)), data.bounds)
        assertTrue(data.sortedByX)

        val oldData = before.require(key).data
        assertEquals(
            ChartBounds(ChartRange(-100.0, 100.0), ChartRange(-1000.0, 1000.0)),
            oldData.bounds,
        )
        assertFalse(oldData.sortedByX)
    }

    @Test
    fun deterministicRandomAppendAndRollingSequenceMatchesAReferenceList() {
        val random = Random(0x51A7)
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))
        val expected = mutableListOf<ExpectedSample>()
        val limits = listOf<Int?>(null, 1, 2, 7, 31, 255, 257, 1024)
        var nextSampleId = 0L

        repeat(500) {
            val batch = List(random.nextInt(0, 25)) {
                ChartPoint(random.nextInt(-500, 501), random.nextInt(-500, 501))
            }
            val maxPoints = limits[random.nextInt(limits.size)]
            val before = store.snapshot

            val changed = store.append(key, batch, maxPoints)
            nextSampleId = appendExpected(expected, batch, maxPoints, nextSampleId)

            if (batch.isEmpty()) {
                assertFalse(changed)
                assertSame(before, store.snapshot)
            } else {
                assertTrue(changed)
            }
            assertDataMatches(store.snapshot.require(key).data, expected)
        }
    }
}

private data class ExpectedSample(
    val point: ChartPoint,
    val sampleId: Long,
)

private data class RetainedSnapshot(
    val snapshot: ChartDataSnapshot,
    val samples: List<ExpectedSample>,
)

private fun assertDataMatches(data: XyData, expected: List<ExpectedSample>) {
    val expectedPoints = expected.map(ExpectedSample::point)
    val expectedSampleIds = expected.map(ExpectedSample::sampleId)

    assertEquals(expectedPoints, data.points)
    assertEquals(expectedSampleIds, expected.indices.map(data::sampleIdAt))
    assertEquals(ChartBounds.from(expectedPoints), data.bounds)
    assertEquals(
        expectedPoints.zipWithNext().all { (left, right) -> left.x <= right.x },
        data.sortedByX,
    )
    expectedSampleIds.forEachIndexed { index, sampleId ->
        assertEquals(index, data.indexOfSample(sampleId))
    }
}

private fun appendExpected(
    expected: MutableList<ExpectedSample>,
    points: List<ChartPoint>,
    maxPoints: Int?,
    nextSampleId: Long,
): Long {
    if (points.isEmpty()) return nextSampleId

    points.forEachIndexed { index, point ->
        expected += ExpectedSample(point, nextSampleId + index)
    }
    if (maxPoints != null && expected.size > maxPoints) {
        expected.subList(0, expected.size - maxPoints).clear()
    }
    return nextSampleId + points.size
}

private fun pointForId(sampleId: Long): ChartPoint =
    ChartPoint(sampleId.toDouble(), (sampleId % 23L).toDouble())

private fun explicitXyData(points: List<ChartPoint>, sampleIds: List<Long>): XyData {
    require(points.size == sampleIds.size)
    val ownedPoints = points.toList()
    val ownedSampleIds = sampleIds.toList()

    return object : XyData {
        override val size: Int get() = ownedPoints.size
        override val bounds: ChartBounds? get() = ChartBounds.from(ownedPoints)
        override val sortedByX: Boolean
            get() = ownedPoints.zipWithNext().all { (left, right) -> left.x <= right.x }
        override val suggestedBarWidth: Double = 1.0
        override val points: List<ChartPoint> get() = ownedPoints

        override fun xAt(index: Int): Double = ownedPoints[index].x
        override fun yAt(index: Int): Double = ownedPoints[index].y
        override fun sampleIdAt(index: Int): Long = ownedSampleIds[index]
        override fun indexOfSample(id: Long): Int = ownedSampleIds.indexOf(id)
    }
}
