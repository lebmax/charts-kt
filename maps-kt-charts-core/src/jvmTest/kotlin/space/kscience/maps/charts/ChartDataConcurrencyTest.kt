package space.kscience.maps.charts

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChartDataConcurrencyTest {
    @Test
    fun concurrentTransactionsDoNotLoseUpdatesOrRerunUserCode() {
        val store = ChartDataStore()
        val first = store.addXy("first", xyData(emptyList()))
        val second = store.addXy("second", xyData(emptyList()))
        val initial = store.snapshot
        val recordings = AtomicInteger()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val jobs = List(4) { writer ->
                executor.submit {
                    check(start.await(10, TimeUnit.SECONDS))
                    repeat(60) { index ->
                        val point = ChartPoint(writer, index)
                        store.update {
                            recordings.incrementAndGet()
                            append(first, listOf(point))
                            append(second, listOf(point))
                        }
                        val observed = store.snapshot
                        assertEquals(observed.require(first).data.points, observed.require(second).data.points)
                    }
                }
            }
            start.countDown()
            jobs.forEach { it.get(30, TimeUnit.SECONDS) }

            val current = store.snapshot
            val data = current.require(first).data
            assertEquals(240, recordings.get())
            assertEquals(240, data.size)
            assertEquals(initial.revision + 240, current.revision)
            assertEquals(240, data.points.toSet().size)
            assertEquals((0L until 240L).toList(), List(data.size) { data.sampleIdAt(it) })
            assertTrue(initial.require(first).data.points.isEmpty())
            assertTrue(initial.require(second).data.points.isEmpty())
        } finally {
            start.countDown()
            executor.shutdownNow()
            check(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }
}
