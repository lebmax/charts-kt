package space.kscience.maps.charts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChartDataStoreTest {
    @Test
    fun repeatedAppendsInTransactionMatchSequentialRollingAndKeepOldSnapshot() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))))
        val other = store.addXy("other", xyData(emptyList()))
        val before = store.snapshot
        store.update {
            append(key, listOf(ChartPoint(2, 2), ChartPoint(3, 3)), maxPoints = 2)
            append(other, listOf(ChartPoint(0, 1)))
            append(key, listOf(ChartPoint(4, 4)))
        }
        val result = store.snapshot.require(key).data
        assertEquals(listOf(2.0, 3.0, 4.0), result.points.map { it.x })
        assertEquals(listOf(2L, 3L, 4L), (0 until result.size).map(result::sampleIdAt))
        assertEquals(before.revision + 1, store.snapshot.revision)
        assertEquals(listOf(0.0, 1.0), before.require(key).data.points.map { it.x })
    }

    @Test
    fun appendReplaceAppendInOneTransactionUsesReplacementAsTheAppendBase() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))))
        val before = store.snapshot

        assertTrue(store.update {
            append(key, listOf(ChartPoint(2, 2)))
            replace(key, xyData(listOf(ChartPoint(10, 10), ChartPoint(11, 11))))
            append(key, listOf(ChartPoint(12, 12)), maxPoints = 2)
        })

        val result = store.snapshot.require(key)
        assertEquals(before.revision + 1L, store.snapshot.revision)
        assertEquals(listOf(11.0, 12.0), result.data.points.map { it.x })
        assertEquals(listOf(1L, 2L), (0 until result.data.size).map(result.data::sampleIdAt))
        assertTrue(result.generation > before.require(key).generation)
    }

    @Test
    fun replacingOwnedGridReusesPayloadAndStartsNewGeneration() {
        val store = ChartDataStore()
        val grid = gridData(listOf(0.0), listOf(0.0), listOf(listOf(1.0)))
        val key = store.addGrid("grid", grid)
        val before = store.snapshot.require(key)
        store.replace(key, grid)
        assertSame(grid, store.snapshot.require(key).data)
        assertTrue(store.snapshot.require(key).generation > before.generation)
    }

    @Test
    fun snapshotsExposeReadOnlyState() {
        val store = ChartDataStore()

        assertTrue(store.snapshots !is MutableStateFlow<*>)
        assertSame(store.snapshot, store.snapshots.value)
    }

    @Test
    fun transactionPublishesOneRevisionAndRollsBackOnFailure() {
        val store = ChartDataStore()
        val xy = store.addXy("signal", xyData(listOf(ChartPoint(0.0, 0.0))))
        val grid = store.addGrid("heat", gridData(listOf(0.0), listOf(0.0), listOf(listOf(1.0))))
        val before = store.snapshot
        val beforeRevision = before.revision

        assertFailsWith<IllegalArgumentException> {
            store.update {
                append(xy, listOf(ChartPoint(1.0, 1.0)))
                replace(DatasetKey<GridData>(Any(), "foreign"), gridData(emptyList(), emptyList(), emptyList()))
            }
        }
        assertSame(before, store.snapshot)
        assertEquals(beforeRevision, store.snapshot.revision)

        assertTrue(store.update {
            append(xy, listOf(ChartPoint(1.0, 1.0)))
            replace(grid, gridData(listOf(0.0), listOf(0.0), listOf(listOf(2.0))))
        })
        assertEquals(beforeRevision + 1L, store.snapshot.revision)
        assertEquals(2, store.snapshot.require(xy).data.let { it as XyData }.size)
        assertEquals(2.0, store.snapshot.require(grid).data.valueRange!!.min)
    }

    @Test
    fun noOpsDoNotPublishAndOldSnapshotsRemainStable() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0.0, 0.0))))
        val before = store.snapshot

        assertFalse(store.append(key, emptyList()))
        assertSame(before, store.snapshot)

        store.append(key, listOf(ChartPoint(1.0, 1.0)))
        assertEquals(1, before.require(key).data.let { it as XyData }.size)
        assertEquals(2, store.snapshot.require(key).data.let { it as XyData }.size)
        store.remove(key)
        assertFalse(store.update { remove(key) })
    }

    @Test
    fun rollingPreservesRetainedSampleIdsAndReplaceStartsGeneration() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0.0, 0.0), ChartPoint(1.0, 1.0))))
        val initial = store.snapshot.require(key)
        val retainedId = initial.data.sampleIdAt(1)

        store.append(key, listOf(ChartPoint(2.0, 2.0), ChartPoint(3.0, 3.0)), maxPoints = 3)
        val rolling = store.snapshot.require(key)
        assertEquals(listOf(1.0, 2.0, 3.0), rolling.data.points.map { it.x })
        assertEquals(retainedId, rolling.data.sampleIdAt(0))
        assertEquals(initial.generation, rolling.generation)

        store.replace(key, xyData(listOf(ChartPoint(10.0, 10.0))))
        val replaced = store.snapshot.require(key)
        assertTrue(replaced.generation > rolling.generation)
        assertEquals(store.snapshot.revision, replaced.generation)
        store.remove(key)
        assertEquals(null, store.snapshot[key])
        val reinserted = store.addXy("signal", xyData(emptyList()))
        assertTrue(store.snapshot.require(reinserted).generation > replaced.generation)
    }

    @Test
    fun severalRollingAppendsKeepTheExpectedWindowAndStableIds() {
        val store = ChartDataStore()
        val key = store.addXy(
            "signal",
            xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1), ChartPoint(2, 2))),
        )

        store.append(key, listOf(ChartPoint(3, 3)), maxPoints = 3)
        store.append(key, listOf(ChartPoint(4, 4), ChartPoint(5, 5)), maxPoints = 3)
        store.append(key, listOf(ChartPoint(6, 6)), maxPoints = 2)

        val result = store.snapshot.require(key)
        assertEquals(listOf(5.0, 6.0), result.data.points.map { it.x })
        assertEquals(listOf(5L, 6L), (0 until result.data.size).map(result.data::sampleIdAt))
    }

    @Test
    fun concurrentAppendsKeepAllAcceptedSamples() = runTest {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))

        val jobs = (0 until 6).map { worker ->
            async(Dispatchers.Default) {
                repeat(20) { index -> store.append(key, listOf(ChartPoint(worker.toDouble(), index.toDouble()))) }
            }
        }
        jobs.forEach { it.await() }

        val data = store.snapshot.require(key).data
        val actual = data.points.toSet()
        val expected = (0 until 6).flatMap { worker ->
            (0 until 20).map { index -> ChartPoint(worker.toDouble(), index.toDouble()) }
        }.toSet()
        val ids = (0 until data.size).map(data::sampleIdAt)

        assertEquals(120, data.size)
        assertEquals(expected, actual)
        assertEquals(data.size, ids.toSet().size)
        assertEquals((0L until 120L).toList(), ids.sorted())
    }

    @Test
    fun flowBindingsStopAfterCancellation() = runTest {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val binding = store.bindBatches(this, key, flow {
            emit(listOf(ChartPoint(0.0, 0.0)))
            gate.await()
            emit(listOf(ChartPoint(1.0, 1.0)))
        })
        runCurrent()
        assertEquals(1, store.snapshot.require(key).data.size)

        binding.cancel()
        binding.join()
        assertEquals(1, store.snapshot.require(key).data.size)
    }
}
