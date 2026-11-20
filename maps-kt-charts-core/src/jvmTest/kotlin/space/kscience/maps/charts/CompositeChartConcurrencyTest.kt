package space.kscience.maps.charts

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.Flow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CompositeChartConcurrencyTest {
    @Test
    fun aDelayedCaptureCannotReplaceANewerCanonicalSnapshot() {
        val a = ChartDataStore()
        val b = ChartDataStore()
        val ka = a.addXy("a", xyData(emptyList()))
        val kb = b.addXy("b", xyData(emptyList()))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pause = AtomicBoolean(false)
        val delayedA = object : ChartDataSource {
            override val snapshots: Flow<ChartDataSnapshot> get() = a.snapshots
            override val snapshot: ChartDataSnapshot
                get() {
                    val captured = a.snapshot
                    if (pause.compareAndSet(true, false)) {
                        entered.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                    return captured
                }
        }
        val source = composeChartDataSources(delayedA, b)
        val executor = Executors.newSingleThreadExecutor()
        try {
            pause.set(true)
            val slow = executor.submit<ChartDataSnapshot> { source.snapshot }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            a.append(ka, listOf(ChartPoint(1, 1)))
            b.append(kb, listOf(ChartPoint(1, 2)))
            val newer = source.snapshot
            release.countDown()
            assertSame(newer, slow.get(10, TimeUnit.SECONDS))
            assertSame(newer, source.snapshot)
            assertSame(a.snapshot.require(ka), newer.require(ka))
            assertSame(b.snapshot.require(kb), newer.require(kb))
            assertEquals(1L, newer.revision)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }
}
