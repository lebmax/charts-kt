package space.kscience.maps.charts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChartDataStoreTest {
    @Test
    fun readersShareDataWithoutCopying() {
        val store = ChartDataStore()
        val data = xyData(listOf(ChartPoint(1, 2)))
        val key = store.addXy("signal", data)
        val source: ChartDataSource = store

        assertSame(store.snapshot, source.snapshot)
        assertSame(data, source.snapshot.require(key).data)
        assertSame(source.snapshot.require(key), source.snapshot[key])
    }

    @Test
    fun independentStoresShareOwnedDataButNotUpdates() {
        val firstStore = ChartDataStore()
        val secondStore = ChartDataStore()
        val data = xyData(listOf(ChartPoint(1, 2)))
        val first = firstStore.addXy("signal", data)
        val second = secondStore.addXy("signal", data)
        val secondSnapshot = secondStore.snapshot

        assertSame(data, firstStore.snapshot.require(first).data)
        assertSame(data, secondStore.snapshot.require(second).data)
        firstStore.append(first, listOf(ChartPoint(3, 4)))

        assertSame(secondSnapshot, secondStore.snapshot)
        assertSame(data, secondStore.snapshot.require(second).data)
        assertEquals(listOf(ChartPoint(1, 2)), secondStore.snapshot.require(second).data.points)
        assertEquals(2, firstStore.snapshot.require(first).data.size)
    }

    @Test
    fun storeFreezesCustomImplementationsBeforePublication() {
        val store = ChartDataStore()
        var x = 1.0
        val input = object : XyData by xyData(listOf(ChartPoint(0, 2))) {
            override fun xAt(index: Int): Double = x
        }
        val key = store.addXy("external", input)
        val original = store.snapshot
        x = 3.0

        assertEquals(1.0, original.require(key).data.xAt(0))
        store.replace(key, input)
        x = 5.0

        assertEquals(3.0, store.snapshot.require(key).data.xAt(0))
        assertEquals(1.0, original.require(key).data.xAt(0))
        assertEquals(ChartRange(3.0, 3.0), store.snapshot.require(key).data.bounds?.x)
    }

    @Test
    fun invalidReplacementLeavesSnapshotUntouched() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(1, 2))))
        val original = store.snapshot
        val invalid = object : XyData by original.require(key).data {
            override fun xAt(index: Int): Double = Double.NaN
        }

        assertFailsWith<IllegalArgumentException> { store.replace(key, invalid) }
        assertSame(original, store.snapshot)
    }

    @Test
    fun updatesPreservePreviousSnapshotsAndUnchangedDatasets() {
        val store = ChartDataStore()
        val first = store.addXy("first", xyData(listOf(ChartPoint(0, 1))))
        val second = store.addXy("second", xyData(listOf(ChartPoint(2, 3))))
        val old = store.snapshot

        assertTrue(store.append(first, listOf(ChartPoint(1, 2))))

        val current = store.snapshot
        assertNotSame(old, current)
        assertEquals(listOf(ChartPoint(0, 1)), old.require(first).data.points)
        assertEquals(listOf(ChartPoint(0, 1), ChartPoint(1, 2)), current.require(first).data.points)
        assertSame(old.require(second), current.require(second))
        assertEquals(old.revision + 1, current.revision)
        assertEquals(old.require(first).generation, current.require(first).generation)
        assertEquals(current.revision, current.require(first).revision)
    }

    @Test
    fun rollingWindowRetainsSampleIds() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))))
        val old = store.snapshot.require(key).data

        store.append(key, listOf(ChartPoint(2, 2), ChartPoint(3, 3)), maxPoints = 3)

        val data = store.snapshot.require(key).data
        assertEquals(listOf(ChartPoint(1, 1), ChartPoint(2, 2), ChartPoint(3, 3)), data.points)
        assertEquals(old.sampleIdAt(1), data.sampleIdAt(0))
        assertEquals(-1, data.indexOfSample(old.sampleIdAt(0)))
        assertEquals(2, data.indexOfSample(data.sampleIdAt(2)))
        assertNotEquals(data.sampleIdAt(1), data.sampleIdAt(2))
    }

    @Test
    fun rollingWindowDoesNotReuseDiscardedExternalSampleIds() {
        val store = ChartDataStore()
        val external = object : XyData by xyData(listOf(ChartPoint(0, 0), ChartPoint(1, 1))) {
            override fun sampleIdAt(index: Int): Long = if (index == 0) 100L else 5L
        }
        val key = store.addXy("external", external)

        store.append(key, listOf(ChartPoint(2, 2)), maxPoints = 1)
        assertEquals(101L, store.snapshot.require(key).data.sampleIdAt(0))
        store.append(key, listOf(ChartPoint(3, 3)), maxPoints = 1)
        assertEquals(102L, store.snapshot.require(key).data.sampleIdAt(0))
    }

    @Test
    fun replacementStartsNewGeneration() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))
        val before = store.snapshot.require(key)
        val replacement = xyData(listOf(ChartPoint(4, 5)))

        store.replace(key, replacement)

        val after = store.snapshot.require(key)
        assertSame(key, after.key)
        assertSame(replacement, after.data)
        assertTrue(after.generation > before.generation)
        assertEquals(after.generation, after.revision)
        assertTrue(before.data.points.isEmpty())
    }

    @Test
    fun replacementsUseTheKeysDataViewForMultiViewInputs() {
        val store = ChartDataStore()
        val first = MultiViewData(1.0)
        val xyKey = store.addXy("xy", first)
        val gridKey = store.addGrid("grid", first)
        val original = store.snapshot

        assertTrue(store.update {
            replace(xyKey, MultiViewData(2.0))
            replace(gridKey, MultiViewData(2.0))
        })

        assertEquals(listOf(ChartPoint(0, 0)), store.snapshot.require(xyKey).data.points)
        assertEquals(2.0, store.snapshot.require(gridKey).data.valueAt(0, 0))
        assertEquals(1.0, original.require(gridKey).data.valueAt(0, 0))
        assertEquals(store.snapshot.revision, store.snapshot.require(xyKey).generation)
        assertEquals(store.snapshot.revision, store.snapshot.require(gridKey).generation)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun erasedKeysCannotChangeDatasetKind() {
        val store = ChartDataStore()
        val xy = xyData(listOf(ChartPoint(0, 0)))
        val grid = gridData(listOf(0.0), listOf(0.0), listOf(listOf(1.0)))
        val xyKey = store.addXy("xy", xy) as DatasetKey<ChartData>
        val gridKey = store.addGrid("grid", grid) as DatasetKey<ChartData>
        val original = store.snapshot

        assertFailsWith<IllegalArgumentException> { store.replace(xyKey, grid) }
        assertSame(original, store.snapshot)
        assertFailsWith<IllegalArgumentException> { store.replace(gridKey, xy) }
        assertSame(original, store.snapshot)
    }

    @Test
    fun transactionPublishesBothDatasetsAtOneRevision() {
        val store = ChartDataStore()
        val first = store.addXy("first", xyData(emptyList()))
        val second = store.addXy("second", xyData(emptyList()))
        val revision = store.snapshot.revision

        assertTrue(store.update {
            append(first, listOf(ChartPoint(1, 2)))
            append(second, listOf(ChartPoint(3, 4)))
        })

        assertEquals(revision + 1, store.snapshot.revision)
        assertEquals(store.snapshot.revision, store.snapshot.require(first).revision)
        assertEquals(store.snapshot.revision, store.snapshot.require(second).revision)
    }

    @Test
    fun transactionFailureDoesNotPublishPartialChanges() {
        val store = ChartDataStore()
        val first = store.addXy("first", xyData(emptyList()))
        val removed = store.addXy("removed", xyData(emptyList()))
        store.remove(removed)
        val before = store.snapshot

        assertFailsWith<IllegalArgumentException> {
            store.update {
                append(first, listOf(ChartPoint(1, 2)))
                append(removed, listOf(ChartPoint(3, 4)))
            }
        }

        assertSame(before, store.snapshot)
        assertFailsWith<IllegalStateException> {
            store.update {
                append(first, listOf(ChartPoint(5, 6)))
                error("Cancelled transaction")
            }
        }
        assertSame(before, store.snapshot)
    }

    @Test
    fun transactionCapturesAppendInputsAndKeepsOperationOrder() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(listOf(ChartPoint(0, 0))))
        val batch = mutableListOf(ChartPoint(1, 1))

        store.update {
            append(key, batch, maxPoints = 1)
            batch[0] = ChartPoint(100, 100)
            append(key, listOf(ChartPoint(2, 2)))
        }
        assertEquals(listOf(ChartPoint(1, 1), ChartPoint(2, 2)), store.snapshot.require(key).data.points)

        store.update {
            append(key, listOf(ChartPoint(3, 3)))
            replace(key, xyData(listOf(ChartPoint(4, 4))))
            append(key, listOf(ChartPoint(5, 5)))
        }
        assertEquals(listOf(ChartPoint(4, 4), ChartPoint(5, 5)), store.snapshot.require(key).data.points)
    }

    @Test
    fun retainedTransactionCannotChangePublishedState() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))
        lateinit var recorded: ChartDataTransaction

        store.update {
            recorded = this
            append(key, listOf(ChartPoint(1, 2)))
        }
        val published = store.snapshot
        recorded.append(key, listOf(ChartPoint(3, 4)))
        recorded.remove(key)

        assertSame(published, store.snapshot)
        assertEquals(listOf(ChartPoint(1, 2)), published.require(key).data.points)
    }

    @Test
    fun keysAreScopedToTheirSourceNotTheirName() {
        val firstStore = ChartDataStore()
        val secondStore = ChartDataStore()
        val first = firstStore.addXy("signal", xyData(emptyList()))
        val sameName = firstStore.addXy("signal", xyData(emptyList()))
        val second = secondStore.addXy("signal", xyData(emptyList()))
        val before = secondStore.snapshot

        assertNotEquals(first, second)
        assertNotEquals(first, sameName)
        assertSame(first, firstStore.snapshot.require(first).key)
        assertSame(sameName, firstStore.snapshot.require(sameName).key)
        assertNotEquals(firstStore.snapshot.sourceIdentity, secondStore.snapshot.sourceIdentity)
        assertNull(secondStore.snapshot[first])
        assertFailsWith<NoSuchElementException> { secondStore.snapshot.require(first) }
        assertFailsWith<IllegalArgumentException> { secondStore.append(first, listOf(ChartPoint(1, 2))) }
        assertFailsWith<IllegalArgumentException> { secondStore.replace(first, xyData(emptyList())) }
        assertFailsWith<IllegalArgumentException> { secondStore.remove(first) }
        assertSame(before, secondStore.snapshot)
    }

    @Test
    fun gridReplacementAndRemovalPreservePreviousData() {
        val store = ChartDataStore()
        val original = gridData(listOf(0.0), listOf(0.0), listOf(listOf(1.0)))
        val key = store.addGrid("heat", original)
        val old = store.snapshot
        val replacement = gridData(listOf(0.0), listOf(0.0), listOf(listOf(null)))

        store.replace(key, replacement)
        assertSame(replacement, store.snapshot.require(key).data)
        assertTrue(store.remove(key))
        assertNull(store.snapshot[key])
        assertSame(original, old.require(key).data)
        assertFalse(store.remove(key))
    }

    @Test
    fun emptyUpdatesDoNotPublishAndInvalidWindowIsRejected() {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))
        val before = store.snapshot

        assertFalse(store.update {})
        assertFalse(store.append(key, emptyList()))
        assertFailsWith<IllegalArgumentException> { store.append(key, emptyList(), maxPoints = 0) }
        assertSame(before, store.snapshot)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun observersReceiveInitialAndCommittedSnapshotsOnly() = runTest {
        val store = ChartDataStore()
        val key = store.addXy("signal", xyData(emptyList()))
        val received = mutableListOf<ChartDataSnapshot>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.snapshots.collect { received += it }
        }
        val initial = store.snapshot

        store.update {
            append(key, listOf(ChartPoint(1, 2)))
            append(key, listOf(ChartPoint(3, 4)))
        }

        assertEquals(2, received.size)
        assertSame(initial, received[0])
        assertSame(store.snapshot, received[1])
        assertEquals(2, received[1].require(key).data.size)
    }

    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    private class MultiViewData(value: Double) :
        XyData by xyData(listOf(ChartPoint(0, 0))),
        GridData by gridData(listOf(0.0), listOf(0.0), listOf(listOf(value))) {
        override fun xAt(index: Int): Double = 0.0
        override fun yAt(index: Int): Double = 0.0
    }
}
