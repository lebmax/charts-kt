package space.kscience.maps.charts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CompositeChartDataSourceTest {
    @Test
    fun snapshotsReuseEntriesAndPublishEachDistinctSourceVectorOnce() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("signal", xyData(listOf(ChartPoint(0, 0))))
        val kb = b.addXy("signal", xyData(listOf(ChartPoint(0, 10))))
        repeat(5) { b.append(kb, listOf(ChartPoint(it + 1, it))) }
        val source = composeChartDataSources(a, b)
        val before = source.snapshot
        assertSame(before, source.snapshot)
        a.append(ka, listOf(ChartPoint(1, 1)))
        val after = source.snapshot
        assertEquals(before.revision + 1L, after.revision)
        assertSame(before.sourceIdentity, after.sourceIdentity)
        assertSame(before.require(kb), after.require(kb))
        assertSame(a.snapshot.require(ka), after.require(ka))
        assertSame(after, source.snapshot)
        assertEquals(1, before.require(ka).data.size)
        b.append(kb, listOf(ChartPoint(7, 7)))
        assertEquals(after.revision + 1L, source.snapshot.revision)
    }

    @Test
    fun nestedSourcesDeduplicateOwnersAndRetainAtomicStoreTransactions() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val x = a.addXy("x", xyData(emptyList()))
        val y = a.addXy("y", xyData(emptyList()))
        val source = composeChartDataSources(composeChartDataSources(a, b), a)
        a.update {
            append(x, listOf(ChartPoint(1, 1)))
            append(y, listOf(ChartPoint(1, 2)))
        }
        val captured = source.snapshot
        assertSame(a.snapshot.require(x), captured.require(x))
        assertSame(a.snapshot.require(y), captured.require(y))
        assertEquals(captured.require(x).revision, captured.require(y).revision)
        assertSame(a, composeChartDataSources(a, a))
        val alias = object : ChartDataSource by a {}
        assertFailsWith<IllegalArgumentException> { composeChartDataSources(a, alias) }
    }

    @Test
    fun collectorsAndSynchronousReadsShareOneCanonicalRevisionAndCancelUpstreams() = runTest {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val key = a.addXy("signal", xyData(emptyList()))
        val countedA = CountedSource(a)
        val countedB = CountedSource(b)
        val source = composeChartDataSources(countedA, countedB)
        assertEquals(0, countedA.collectors)
        val first = mutableListOf<ChartDataSnapshot>()
        val second = mutableListOf<ChartDataSnapshot>()
        val j1 = launch { source.snapshots.collect { first += it } }
        val j2 = launch { source.snapshots.collect { second += it } }
        runCurrent()
        assertEquals(2, countedA.collectors)
        assertSame(first.last(), second.last())
        a.append(key, listOf(ChartPoint(1, 1)))
        val synchronous = source.snapshot
        runCurrent()
        assertSame(synchronous, first.last())
        assertSame(synchronous, second.last())
        j1.cancel()
        runCurrent()
        assertEquals(1, countedA.collectors)
        j2.cancel()
        runCurrent()
        assertEquals(0, countedA.collectors)
        assertEquals(0, countedB.collectors)
        a.append(key, listOf(ChartPoint(2, 2)))
        assertEquals(2, source.snapshot.require(key).data.size)
    }

    @Test
    fun changingSourceIdentityIsRejectedWithoutReplacingTheCurrentSnapshot() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val c = ChartDataStore()
        var active: ChartDataSource = a
        val alias = object : ChartDataSource {
            override val snapshot: ChartDataSnapshot get() = active.snapshot
            override val snapshots: Flow<ChartDataSnapshot> get() = active.snapshots
        }
        val source = composeChartDataSources(alias, b)
        val before = source.snapshot
        active = c
        assertFailsWith<IllegalArgumentException> { source.snapshot }
        active = a
        assertSame(before, source.snapshot)
    }

    @Test
    fun overlappingOwnersBehindAFixedCompositeAreRejectedAtConstruction() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val fixed = composeChartSnapshots(a.snapshot, b.snapshot).asChartDataSource()
        assertFailsWith<IllegalArgumentException> { composeChartDataSources(fixed, a) }
        assertSame(fixed, composeChartDataSources(fixed, fixed))
    }

    @Test
    fun emptyAndIndependentContextsHaveStableSeparateIdentities() {
        val empty = composeChartDataSources()
        assertSame(empty.snapshot, empty.snapshot)
        val a = ChartDataStore()
        val b = ChartDataStore()
        val first = composeChartDataSources(a, b)
        val second = composeChartDataSources(a, b)
        assertNotSame(first.snapshot.sourceIdentity, second.snapshot.sourceIdentity)
        assertTrue(first.snapshot.revision >= 0L)
    }

    private class CountedSource(private val source: ChartDataSource) : ChartDataSource {
        var collectors = 0
        override val snapshot: ChartDataSnapshot get() = source.snapshot
        override val snapshots: Flow<ChartDataSnapshot> = flow {
            collectors++
            try { source.snapshots.collect { emit(it) } } finally { collectors-- }
        }
    }
}
