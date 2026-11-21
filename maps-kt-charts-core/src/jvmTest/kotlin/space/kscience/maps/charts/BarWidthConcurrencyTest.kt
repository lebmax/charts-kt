package space.kscience.maps.charts

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

class BarWidthConcurrencyTest {
    @Test
    fun concurrentWidthReadsPreserveSharedHistoricalBlocks() {
        val store = ChartDataStore()
        val key = store.addXy("width", xyData(List(2048) { ChartPoint(it / 2.0, it.toDouble()) }))
        val snapshots = List(24) { index ->
            val data = store.snapshot.require(key).data
            store.append(key, listOf(ChartPoint(1024.0 + index, index.toDouble())), maxPoints = 2048)
            data
        }
        val expected = snapshots.map { automaticBarWidth(it.points) }
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val futures = List(4) {
                executor.submit<List<Double>> {
                    start.await()
                    snapshots.map { it.suggestedBarWidth }
                }
            }
            start.countDown()
            futures.forEach { assertEquals(expected, it.get(10, TimeUnit.SECONDS)) }
            assertEquals(ChartPoint(0.0, 0.0), snapshots.first().points.first())
        } finally {
            start.countDown()
            executor.shutdownNow()
            check(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }
}
